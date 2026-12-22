package com.biskyt.tubelaunchersidecar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val followed = Subscription("UC" + "a".repeat(22), "Garden Talk")
    private val other = Subscription("UC" + "b".repeat(22), "Other")
    private val account = Account("r", ClientData("c", "s"))
    private val start = SavedState(account = account, subscriptions = listOf(followed, other), followed = setOf(followed.id))

    private fun id(n: Int) = "video%06d".format(n)

    /** The user got to [percent] of video [n] at [at], as a later history read tells it. */
    private fun SavedState.play(n: Int, percent: Int, at: Long = now) =
        Library.history(copy(history = history + (id(99) to 1), historyAt = at), listOf(item(n, percent)), at)
    private fun item(n: Int, percent: Int) = HistoryItem(id(n), "Video $n", followed.id, followed.name, 20 * minute, percent)
    private fun entry(n: Int, daysAgo: Int) = FeedEntry(id(n), "Video $n", now - daysAgo * DAY)
    private fun SavedState.ids() = Library.cards(this, now).map { it.id }

    @Test
    fun `a part-watched video has a card with its place, until it ends`() {
        val part = start.play(1, 25)
        val card = Library.cards(part, now).single()
        assertEquals(listOf(5 * minute, 20 * minute, now), listOf(card.positionMs, card.durationMs, card.at))
        assertEquals("Garden Talk", card.subtitle)
        assertEquals(followed.id, part.videos.getValue(id(1)).channelId)
        assertEquals(emptyList<String>(), part.play(1, 100).ids())
    }

    @Test
    fun `a part-watched video of a channel that is not chosen has no card`() {
        val items = listOf(
            item(1, 40),
            item(2, 40).copy(channelId = other.id, channelName = other.name),
            item(3, 40).copy(channelId = null),
            item(4, 40).copy(channelId = null, channelName = null)
        )
        val s = Library.history(start, items, now)
        assertEquals("a channel with no id counts by its name", listOf(id(1), id(3)), s.ids())
        assertEquals(listOf(id(2)), Library.follow(Library.follow(s, followed.id, false), other.id, true).ids())
    }

    @Test
    fun `a chosen channel keeps its cards when the subscriptions leave it out`() {
        val s = Library.history(start, listOf(item(1, 40)), now)
        assertEquals(listOf(id(1)), s.copy(subscriptions = listOf(other)).ids())
    }

    @Test
    fun `a name that two channels have says nothing about the channel`() {
        val s = Library.history(start, listOf(item(1, 40).copy(channelId = null)), now)
        assertTrue(s.copy(subscriptions = s.subscriptions + other.copy(name = followed.name)).ids().isEmpty())
    }

    @Test
    fun `a video with no channel id takes its channel's new name`() {
        val s = Library.history(start, listOf(item(1, 40).copy(channelId = null)), now)
        val renamed = s.copy(subscriptions = listOf(followed.copy(name = "Garden Talk TV")))
        val again = Library.history(renamed, listOf(item(1, 50).copy(channelId = null, channelName = "Garden Talk TV")), now + 1000)
        assertEquals(listOf(id(1)), again.ids())
    }

    @Test
    fun `a look and a live stream get no card`() {
        val items = listOf(item(1, 2), item(2, 40).copy(durationMs = 0))
        assertEquals(emptyList<String>(), Library.history(start, items, now).ids())
    }

    @Test
    fun `only the followed channels' newest videos have cards`() {
        var s = start.copy(settings = Settings(newPerChannel = 2))
        s = Library.feed(s, followed, listOf(entry(1, 1), entry(2, 2), entry(3, 3), entry(4, 30)), now)
        s = Library.feed(s, other, listOf(entry(5, 1)), now)
        assertEquals(listOf(id(1), id(2)), s.ids())
        assertEquals("New · Garden Talk", Library.cards(s, now).first().subtitle)
        assertEquals(emptyList<String>(), Library.follow(s, followed.id, false).ids())
        assertEquals(emptyList<String>(), Library.cards(s, now + 8 * DAY).map { it.id })
    }

    @Test
    fun `a new video that was watched is not new`() {
        val s = Library.feed(start, followed, listOf(entry(1, 1), entry(2, 1)), now)
        assertEquals(listOf(id(2)), s.play(1, 100).ids())
    }

    @Test
    fun `the first history read gives cards in its order`() {
        val s = Library.history(start, listOf(item(1, 40), item(2, 100), item(3, 10)), now)
        assertEquals(listOf(id(1), id(3)), s.ids())
        assertEquals(8 * minute, Library.cards(s, now).first().positionMs)
    }

    @Test
    fun `a later read takes only what changed, not older videos that came into view`() {
        val first = Library.history(start, listOf(item(1, 40), item(2, 10)), now - DAY)
        val before = first.videos.getValue(id(1)).lastWatchedAt
        val s = Library.history(first, listOf(item(3, 20), item(1, 40), item(4, 30)), now)
        assertTrue(s.videos.getValue(id(3)).lastWatchedAt > now - minute)
        assertEquals(before, s.videos.getValue(id(1)).lastWatchedAt)
        assertFalse(id(4) in s.videos)
    }

    @Test
    fun `a place that YouTube tells again is taken, also when it is close to the old one`() {
        val s = Library.history(start.play(1, 40, now - DAY), listOf(item(1, 45)), now)
        assertEquals(9 * minute, s.videos.getValue(id(1)).positionMs)
    }

    @Test
    fun `a new sign-in to the same account brings no removed card back`() {
        val removed = Library.remove(start.play(1, 33, now - DAY), id(1), now - DAY)
        val again = Library.history(Library.signIn(removed, account), listOf(item(1, 33)), now)
        assertEquals(emptyList<String>(), again.ids())
    }

    @Test
    fun `a removed card comes back only when the video is watched again`() {
        val part = start.play(1, 25, now - minute)
        val removed = Library.remove(part, id(1), now)
        assertEquals(emptyList<String>(), removed.ids())
        assertEquals(listOf(id(1)), removed.play(1, 30, now + 1).ids())
        val new = Library.remove(Library.feed(start, followed, listOf(entry(2, 1)), now), id(2), now)
        assertEquals(emptyList<String>(), Library.feed(new, followed, listOf(entry(2, 1)), now).ids())
    }

    @Test
    fun `a video marked as watched stays so while YouTube's place is the same`() {
        val s = Library.markWatched(Library.history(start, listOf(item(1, 40)), now), id(1), now)
        assertEquals(emptyList<String>(), Library.history(s, listOf(item(1, 40)), now + minute).ids())
    }

    @Test
    fun `a card removed or marked just after the video stays away at the next read, until a later play`() {
        val read = Library.history(start, listOf(item(1, 40)), now)
        listOf(Library.remove(read, id(1), now + 1), Library.markWatched(read, id(1), now + 1)).forEach { chosen ->
            val next = Library.history(chosen, listOf(item(1, 50)), now + minute)
            assertEquals(emptyList<String>(), next.ids())
            assertEquals(listOf(id(1)), Library.history(next, listOf(item(1, 60)), now + 2 * minute).ids())
        }
    }

    @Test
    fun `there are no cards with no sign-in, and sign-out keeps only the settings`() {
        val s = start.play(1, 25).copy(settings = Settings(newDays = 3))
        assertEquals(1, s.ids().size)
        assertEquals(emptyList<String>(), s.copy(account = null).ids())
        assertEquals(SavedState(settings = Settings(newDays = 3)), Library.signOut(s))
    }

    @Test
    fun `old videos are forgotten`() {
        val s = start.play(1, 25)
        assertEquals(1, Library.prune(s, now + 50 * DAY).videos.size)
        assertEquals(0, Library.prune(s, now + 61 * DAY).videos.size)
    }

    @Test
    fun `a card that the user took off in the launcher stays off until it is watched again`() {
        val part = start.play(1, 25)
        val row = StoredCard(7, Library.cards(part, now).single(), removed = true)
        val removed = Library.removedInLauncher(part, listOf(row))
        assertEquals(emptyList<String>(), removed.ids())
        assertEquals(WatchNextPlan(emptyList(), emptyList(), listOf(7)), plan(listOf(row), Library.cards(removed, now)))
        val again = Library.removedInLauncher(part.play(1, 30, now + 1), listOf(row))
        assertEquals(1, plan(listOf(row), Library.cards(again, now + 1)).insert.size)
    }

    @Test
    fun `the plan updates, adds and deletes, and keeps one row for each card`() {
        val card = Library.cards(start.play(1, 25), now).single()
        val stored = listOf(card, card, card.copy(id = "gone"), card.copy(id = id(3))).mapIndexed { i, c -> StoredCard(i + 1L, c, false) }
        val moved = card.copy(positionMs = 6 * minute)
        val new = card.copy(id = id(2))
        val plan = plan(stored, listOf(moved, new, card.copy(id = id(3))))
        assertEquals(WatchNextPlan(listOf(new), listOf(2L to moved), listOf(1, 3)), plan)
    }

    @Test
    fun `a card's link gives its video`() {
        val video = id(1)
        listOf(
            "intent://www.youtube.com/watch?v=$video#Intent;scheme=https;end",
            "https://www.youtube.com/watch?v=$video&t=5s",
            "vnd.youtube://$video",
            "https://youtu.be/$video"
        ).forEach { assertEquals(it, video, videoIn(it)) }
        assertEquals(null, videoIn("https://www.youtube.com/tv"))
    }
}
