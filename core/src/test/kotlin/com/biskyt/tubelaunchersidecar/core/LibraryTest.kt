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
    private val start = SavedState(subscriptions = listOf(followed, other), followed = setOf(followed.id))

    private fun id(n: Int) = "video%06d".format(n)
    private fun play(n: Int, minutes: Long, of: Long = 20) = Playback(id(n), "Video $n", "Garden Talk", of * minute, minutes * minute)
    private fun item(n: Int, percent: Int) = HistoryItem(id(n), "Video $n", other.id, "Other", 20 * minute, percent)
    private fun entry(n: Int, daysAgo: Int) = FeedEntry(id(n), "Video $n", now - daysAgo * DAY)
    private fun SavedState.ids() = Library.cards(this, now).map { it.id }

    @Test
    fun `a part-watched video has a card with its place, until it ends`() {
        val part = Library.played(start, play(1, 5), now)
        val card = Library.cards(part, now).single()
        assertEquals(listOf(5 * minute, 20 * minute, now), listOf(card.positionMs, card.durationMs, card.at))
        assertEquals("Garden Talk", card.subtitle)
        assertEquals(followed.id, part.videos.getValue(id(1)).channelId)
        assertEquals(emptyList<String>(), Library.played(part, play(1, 20), now).ids())
    }

    @Test
    fun `a look at a video changes nothing`() {
        val look = play(1, 0).copy(positionMs = 5_000)
        assertEquals(start, Library.played(start, look, now))
        val part = Library.played(start, play(1, 5), now - minute)
        assertEquals("SmartTube is at 0 before it goes to its saved place", part, Library.played(part, look, now))
    }

    @Test
    fun `a live stream and an id that is not YouTube's get no card`() {
        assertEquals(emptyList<String>(), Library.played(start, play(1, 5, of = 0), now).ids())
        assertEquals(start, Library.played(start, play(1, 5).copy(id = "x/../y"), now))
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
    fun `a new video that was watched here or elsewhere is not new`() {
        val s = Library.feed(start, followed, listOf(entry(1, 1), entry(2, 1)), now)
        assertEquals(listOf(id(2)), Library.played(s, play(1, 20), now).ids())
        assertEquals(listOf(id(2)), Library.history(s, listOf(item(1, 100)), now).ids())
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
    fun `YouTube's older place does not replace the one from this TV`() {
        val read = Library.history(start, listOf(item(1, 10)), now - DAY)
        val here = Library.played(read, play(1, 10), now - minute)
        val late = Library.history(here, listOf(item(1, 20)), now)
        assertEquals(10 * minute, late.videos.getValue(id(1)).positionMs)
        val elsewhere = Library.history(late, listOf(item(1, 80)), now + DAY)
        assertEquals(16 * minute, elsewhere.videos.getValue(id(1)).positionMs)
    }

    @Test
    fun `a removed card comes back only when the video is watched again`() {
        val part = Library.played(start, play(1, 5), now - minute)
        val removed = Library.remove(part, id(1), now)
        assertEquals(emptyList<String>(), removed.ids())
        assertEquals(listOf(id(1)), Library.played(removed, play(1, 6), now + 1).ids())
        val new = Library.remove(Library.feed(start, followed, listOf(entry(2, 1)), now), id(2), now)
        assertEquals(emptyList<String>(), Library.feed(new, followed, listOf(entry(2, 1)), now).ids())
    }

    @Test
    fun `a paused player that closes does not bring a removed card back`() {
        val part = Library.played(start, play(1, 5), now - minute)
        val removed = Library.remove(part, id(1), now)
        assertEquals(removed, Library.played(removed, play(1, 5), now + 1))
    }

    @Test
    fun `a video marked as watched stays so while YouTube's place is the same`() {
        val s = Library.markWatched(Library.history(start, listOf(item(1, 40)), now), id(1), now)
        assertEquals(emptyList<String>(), Library.history(s, listOf(item(1, 40)), now + minute).ids())
    }

    @Test
    fun `sign-out keeps what this TV played`() {
        val s = Library.signOut(Library.played(start, play(1, 5), now))
        assertEquals(listOf(id(1)), s.ids())
        assertTrue(s.followed.isEmpty() && s.subscriptions.isEmpty())
    }

    @Test
    fun `old videos are forgotten`() {
        val s = Library.played(start, play(1, 5), now)
        assertEquals(1, Library.prune(s, now + 50 * DAY).videos.size)
        assertEquals(0, Library.prune(s, now + 61 * DAY).videos.size)
    }

    @Test
    fun `a card that the user took off in the launcher stays off until it is watched again`() {
        val part = Library.played(start, play(1, 5), now)
        val row = StoredCard(7, Library.cards(part, now).single(), removed = true)
        val removed = Library.removedInLauncher(part, listOf(row))
        assertEquals(emptyList<String>(), removed.ids())
        assertEquals(WatchNextPlan(emptyList(), emptyList(), listOf(7)), plan(listOf(row), Library.cards(removed, now)))
        val again = Library.removedInLauncher(Library.played(part, play(1, 6), now + 1), listOf(row))
        assertEquals(1, plan(listOf(row), Library.cards(again, now + 1)).insert.size)
    }

    @Test
    fun `the plan updates, adds and deletes, and keeps one row for each card`() {
        val card = Library.cards(Library.played(start, play(1, 5), now), now).single()
        val stored = listOf(card, card, card.copy(id = "gone"), card.copy(id = id(3))).mapIndexed { i, c -> StoredCard(i + 1L, c, false) }
        val moved = card.copy(positionMs = 6 * minute)
        val new = card.copy(id = id(2))
        val plan = plan(stored, listOf(moved, new, card.copy(id = id(3))))
        assertEquals(WatchNextPlan(listOf(new), listOf(2L to moved), listOf(1, 3)), plan)
    }
}
