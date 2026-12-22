package com.biskyt.tubelaunchersidecar.core

import kotlin.math.abs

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

/** Where SmartTube's player was in a video, from its media session. */
data class Playback(val id: String, val title: String, val channelName: String?, val durationMs: Long, val positionMs: Long)

/** A Continue watching card. [at] orders it among the other apps' cards. */
data class Card(
    val id: String,
    val title: String,
    val subtitle: String?,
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
private const val WATCHED_LEFT_MS = 20 * SECOND

/** Less than this is a look at a video, not a start. */
private const val STARTED_PERCENT = 3
private const val STARTED_MS = MINUTE

/** A shorter video gets no part-watched card. */
private const val SHORTEST_MS = 2 * MINUTE
private const val PART_WATCHED_DAYS = 30
private const val KEEP_DAYS = 60

/** YouTube's percentage is coarse: within this of the position from SmartTube, the exact position stays. */
private const val SAME_PERCENT = 10

/** The gap between the times given to the first history read, which has only an order. */
private const val FIRST_READ_GAP_MS = 3 * HOUR

/** A video's 16:9 picture. The large one does not exist for every video, so the small one shows until the app asked. */
fun pictureUrl(id: String, large: Boolean): String = "https://i.ytimg.com/vi/$id/${if (large) "hq720" else "mqdefault"}.jpg"

private fun percentOf(positionMs: Long, durationMs: Long): Int = if (durationMs <= 0) 0 else (positionMs * 100 / durationMs).toInt()

/** The changes to the saved videos. Each gives a new state, and none reads a clock or the network. */
object Library {
    /** The cards for Continue watching, newest first: the part-watched videos, then the followed channels' new ones. */
    fun cards(state: SavedState, now: Long): List<Card> {
        val s = state.settings
        val part = state.videos.values
            .filter {
                it.positionMs > 0 &&
                    !it.watched &&
                    it.durationMs >= SHORTEST_MS &&
                    it.lastWatchedAt > it.removedAt &&
                    it.lastWatchedAt > now - PART_WATCHED_DAYS * DAY
            }
            .sortedByDescending { it.lastWatchedAt }
            .take(s.partWatched)
            .map { Card(it.id, it.title, it.channelName, it.picture(), it.lastWatchedAt, it.durationMs, it.positionMs) }
        val new = state.videos.values
            .filter {
                it.channelId in state.followed &&
                    it.lastWatchedAt == 0L &&
                    !it.watched &&
                    it.removedAt == 0L &&
                    it.publishedAt > now - s.newDays * DAY
            }
            .groupBy { it.channelId }.values
            .flatMap { videos -> videos.sortedByDescending { it.publishedAt }.take(s.newPerChannel) }
            // With no length: the launcher shows the time left in place of the subtitle, and "New" matters more.
            .map { Card(it.id, it.title, listOfNotNull("New", it.channelName).joinToString(" · "), it.picture(), it.publishedAt, 0, 0) }
        return (part + new).sortedByDescending { it.at }
    }

    private fun Video.picture() = pictureUrl(id, largePicture == true)

    /** SmartTube played [p] here, up to its position at [now]. */
    fun played(state: SavedState, p: Playback, now: Long): SavedState {
        if (!p.id.isVideoId()) return state
        val known = state.videos[p.id]
        // A paused player says the same place again as it closes. That is no new play: a removed card stays away.
        if (known != null && known.lastWatchedAt > 0 && abs(p.positionMs - known.positionMs) < SECOND) return state
        val percent = percentOf(p.positionMs, p.durationMs)
        val watched = p.durationMs > 0 && (percent >= WATCHED_PERCENT || p.durationMs - p.positionMs <= WATCHED_LEFT_MS)
        val started = watched || p.positionMs >= STARTED_MS || (percent >= STARTED_PERCENT && p.positionMs >= STARTED_MS / 2)
        // A look at a video changes nothing. SmartTube is also at 0 for a moment before it goes to its saved position.
        if (!started) return state
        val channelName = p.channelName ?: known?.channelName
        val video = (known ?: Video(p.id, p.title)).copy(
            channelName = channelName,
            channelId = known?.channelId ?: state.subscriptions.singleOrNull { it.name == channelName }?.id,
            durationMs = p.durationMs.takeIf { it > 0 } ?: known?.durationMs ?: 0,
            positionMs = p.positionMs,
            watched = watched,
            lastWatchedAt = now
        )
        return state.with(video)
    }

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
            result = result.with(watchedElsewhere(state.videos[item.id], item, at, state.historyAt))
        }
        // The names and channels of videos that SmartTube told of: its media session has no channel id.
        items.forEach { item ->
            val known = result.videos[item.id] ?: return@forEach
            if (known.channelId == null && item.channelId != null) result = result.with(known.copy(channelId = item.channelId))
        }
        return result.copy(history = items.associate { it.id to it.percent }, historyAt = now)
    }

    /** [known] with what the history says. The position and time from SmartTube on this TV stay if they agree with it. */
    private fun watchedElsewhere(known: Video?, item: HistoryItem, at: Long, lastRead: Long): Video {
        if (known != null && known.lastWatchedAt > 0) {
            // Played on this TV since the last read: SmartTube's own position is newer than YouTube's.
            if (known.lastWatchedAt >= lastRead) return known
            val mine = if (known.watched) 100 else percentOf(known.positionMs, known.durationMs)
            if (mine - item.percent in -SAME_PERCENT..SAME_PERCENT) return known
        }
        val duration = item.durationMs.takeIf { it > 0 } ?: known?.durationMs ?: 0
        return (known ?: Video(item.id, item.title)).copy(
            channelId = known?.channelId ?: item.channelId,
            channelName = known?.channelName ?: item.channelName,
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

    /** Signed out: the account and what came with it go. The videos played on this TV stay. */
    fun signOut(state: SavedState): SavedState = state.copy(
        account = null,
        subscriptions = emptyList(),
        subscriptionsAt = 0,
        followed = emptySet(),
        history = emptyMap(),
        historyAt = 0
    )

    private fun SavedState.with(video: Video) = copy(videos = videos + (video.id to video))

    private fun SavedState.change(id: String, change: (Video) -> Video) = videos[id]?.let { with(change(it)) } ?: this
}
