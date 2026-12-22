package com.biskyt.tubelaunchersidecar.core

/** A video as YouTube's history lists it. [percent] is how much was watched, 0 when YouTube gives none. */
data class HistoryItem(
    val id: String,
    val title: String,
    val channelId: String?,
    val channelName: String?,
    val durationMs: Long,
    val percent: Int
)

/** A video in a channel's public feed. */
data class FeedEntry(val id: String, val title: String, val publishedAt: Long)

/**
 * A Continue watching card. Its [title] is the channel's name (the owner, 2026-12-22), or the video's if the channel is
 * not known. [at] orders it among the other apps' cards.
 */
data class Card(
    val id: String,
    val title: String,
    val subtitle: String,
    val pictureUrl: String,
    val at: Long,
    val durationMs: Long,
    val positionMs: Long
)

private const val SECOND = 1_000L
private const val MINUTE = 60 * SECOND
private const val HOUR = 60 * MINUTE
internal const val DAY = 24 * HOUR

/** From here on, a video counts as watched: YouTube's own mark has no exact rule, and end credits differ. */
private const val WATCHED_PERCENT = 95

/** Less than this is a look at a video, not a start. */
private const val STARTED_PERCENT = 3

/** A shorter video gets no part-watched card. */
private const val SHORTEST_MS = 2 * MINUTE
private const val PART_WATCHED_DAYS = 30
private const val KEEP_DAYS = 60

/** A place that the app made from a percentage can be this far from it. */
private const val SAME_PERCENT = 1

/** The gap between the times given to the first history read, which has only an order. */
private const val FIRST_READ_GAP_MS = 3 * HOUR

/** A video's 16:9 picture. The large one does not exist for every video, so the small one shows until the app asked. */
fun pictureUrl(id: String, large: Boolean): String = "https://i.ytimg.com/vi/$id/${if (large) "hq720" else "mqdefault"}.jpg"

private fun percentOf(positionMs: Long, durationMs: Long): Int = if (durationMs <= 0) 0 else (positionMs * 100 / durationMs).toInt()

/** The changes to the saved videos. Each gives a new state, and none reads a clock or the network. */
object Library {
    /**
     * The cards for Continue watching, newest first: the part-watched videos, then the new ones, only of the
     * followed channels. With no sign-in, there are none.
     */
    fun cards(state: SavedState, now: Long): List<Card> {
        if (state.account == null) return emptyList()
        val s = state.settings
        val videos = state.videos.values.filter { !it.watched && state.channelIdOf(it) in state.followed }
        val part = videos
            .filter {
                it.positionMs > 0 &&
                    it.durationMs >= SHORTEST_MS &&
                    it.lastWatchedAt > it.removedAt &&
                    it.lastWatchedAt > now - PART_WATCHED_DAYS * DAY
            }
            .sortedByDescending { it.lastWatchedAt }
            .take(s.partWatched)
            .map { Card(it.id, it.cardTitle(), it.title, it.picture(), it.lastWatchedAt, it.durationMs, it.positionMs) }
        val new = videos
            .filter {
                it.lastWatchedAt == 0L &&
                    it.removedAt == 0L &&
                    it.publishedAt > now - s.newDays * DAY
            }
            .groupBy { it.channelId }.values
            .flatMap { ofChannel -> ofChannel.sortedByDescending { it.publishedAt }.take(s.newPerChannel) }
            // With no length: the launcher shows the time left in place of the subtitle, and "New" matters more.
            .map { Card(it.id, it.cardTitle(), "New", it.picture(), it.publishedAt, 0, 0) }
        return (part + new).sortedByDescending { it.at }
    }

    private fun Video.cardTitle() = channelName ?: title

    private fun Video.picture() = pictureUrl(id, largePicture == true)

    /**
     * Takes in YouTube's history ([items], newest first), read at [now]. It gives an order and a percentage, but no
     * times. So a video whose percentage changed since the last read was watched after that read. Videos below the
     * last one that the app knew are only older ones that came into view.
     */
    fun history(state: SavedState, items: List<HistoryItem>, now: Long): SavedState {
        if (items.isEmpty()) return state.copy(historyAt = now)
        val first = state.historyAt == 0L || state.history.isEmpty()
        val before = state.history
        val lastKnown = items.indexOfLast { it.id in before }
        var result = state
        items.forEachIndexed { i, item ->
            val older = !first && lastKnown >= 0 && i > lastKnown
            if (older || before[item.id] == item.percent || item.percent < STARTED_PERCENT) return@forEachIndexed
            val at = if (first) now - (i + 1) * FIRST_READ_GAP_MS else maxOf(state.historyAt, now - (i + 1) * SECOND)
            val known = state.videos[item.id]
            result = when {
                // What the user chose after the last read wins: the change found now is probably from before the choice.
                known != null && !first && known.watched && known.lastWatchedAt >= state.historyAt -> result
                known != null && !first && known.removedAt >= state.historyAt -> result.with(watched(known, item, state.historyAt, false))
                else -> result.with(watched(known, item, at, first))
            }
        }
        return result.copy(history = items.associate { it.id to it.percent }, historyAt = now)
    }

    /** [known] with what the history says. On a [first] read, a place that the app knew already is no new play. */
    private fun watched(known: Video?, item: HistoryItem, at: Long, first: Boolean): Video {
        if (first && known != null && known.lastWatchedAt > 0) {
            val mine = if (known.watched) 100 else percentOf(known.positionMs, known.durationMs)
            if (mine - item.percent in -SAME_PERCENT..SAME_PERCENT) return known
        }
        val duration = item.durationMs.takeIf { it > 0 } ?: known?.durationMs ?: 0
        return (known ?: Video(item.id, item.title)).copy(
            channelId = known?.channelId ?: item.channelId,
            channelName = item.channelName ?: known?.channelName,
            durationMs = duration,
            positionMs = duration * item.percent / 100,
            watched = item.percent >= WATCHED_PERCENT,
            lastWatchedAt = at
        )
    }

    /** Takes in the public feed of [channel]. */
    fun feed(state: SavedState, channel: Subscription, entries: List<FeedEntry>, now: Long): SavedState =
        entries.filter { it.id.isVideoId() && it.publishedAt > now - KEEP_DAYS * DAY }.fold(state) { s, e ->
            val known = s.videos[e.id] ?: Video(e.id, e.title)
            s.with(known.copy(title = e.title, channelId = channel.id, channelName = channel.name, publishedAt = e.publishedAt))
        }

    /** Whether the video has the large picture. Null, no answer, changes nothing. */
    fun picture(state: SavedState, id: String, large: Boolean?): SavedState =
        if (large == null) state else state.change(id) { it.copy(largePicture = large) }

    fun markWatched(state: SavedState, id: String, now: Long): SavedState =
        state.change(id) { it.copy(watched = true, lastWatchedAt = maxOf(it.lastWatchedAt, now)) }

    fun remove(state: SavedState, id: String, now: Long): SavedState = state.change(id) { it.copy(removedAt = now) }

    /**
     * Takes in the cards that the user took off in the launcher itself. The time is the card's own, so that a play
     * after it brings the card back.
     */
    fun removedInLauncher(state: SavedState, stored: List<StoredCard>): SavedState = stored.filter { it.removed }
        .fold(state) { s, row -> s.change(row.card.id) { it.copy(removedAt = maxOf(it.removedAt, row.card.at)) } }

    fun follow(state: SavedState, channelId: String, on: Boolean): SavedState =
        state.copy(followed = if (on) state.followed + channelId else state.followed - channelId)

    /** Forgets the videos that no card can use any more. */
    fun prune(state: SavedState, now: Long): SavedState = state.copy(
        videos = state.videos.filterValues { maxOf(it.publishedAt, it.lastWatchedAt, it.removedAt) > now - KEEP_DAYS * DAY }
    )

    /** Signed in. The followed channels stay, for a sign-in that YouTube ended. After a sign-out, there are none. */
    fun signIn(state: SavedState, account: Account): SavedState =
        state.copy(account = account, history = emptyMap(), historyAt = 0, lastError = null)

    /** Signed out by the user: only the settings stay. */
    fun signOut(state: SavedState): SavedState = SavedState(settings = state.settings)

    fun restore(state: SavedState, backup: Backup): SavedState = signIn(state, backup.account)
        .copy(settings = backup.settings, subscriptions = backup.subscriptions, subscriptionsAt = 0, followed = backup.followed)

    private fun SavedState.with(video: Video) = copy(videos = videos + (video.id to video))

    private fun SavedState.change(id: String, change: (Video) -> Video) = videos[id]?.let { with(change(it)) } ?: this
}
