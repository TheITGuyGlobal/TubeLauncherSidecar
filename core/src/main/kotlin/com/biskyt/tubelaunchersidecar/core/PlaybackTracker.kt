package com.biskyt.tubelaunchersidecar.core

/**
 * Follows SmartTube's media session, and says how far each video was played. All times are of one clock that does not
 * jump (Android's elapsedRealtime).
 *
 * When SmartTube goes to its next video, the new position (0) can come before the new video's id. Without care, the
 * old video would lose its place. So a position that falls back to the start counts only once the video stayed the
 * same for [SETTLE_MS].
 */
class PlaybackTracker {
    /** What the session says about its video. */
    data class Media(val id: String, val title: String, val channelName: String?, val durationMs: Long)

    private data class Position(val positionMs: Long, val at: Long, val speed: Float) {
        fun now(t: Long) = (positionMs + ((t - at) * speed).toLong()).coerceAtLeast(0)
    }

    private var media: Media? = null
    private var position: Position? = null

    /** Where the video was before its position fell back to the start, and when that was. */
    private var beforeFall: Position? = null

    /** The session's video is [next] at [now]. Gives how far the last one was played, if this is another one. */
    fun media(next: Media?, now: Long): Playback? {
        val last = media
        if (last != null && next?.id == last.id) {
            media = next.copy(durationMs = next.durationMs.takeIf { it > 0 } ?: last.durationMs)
            return null
        }
        val played = current(now)
        media = next
        // A position that fell back just now is the new video's.
        position = position.takeIf { fell(now) }
        beforeFall = null
        return played
    }

    /** The player is at [positionMs], and goes on at [speed] (0 while it does not play). */
    fun position(positionMs: Long, speed: Float, now: Long) {
        val was = position?.now(now)
        if (was != null && positionMs < START_MS && was > positionMs + START_MS) {
            beforeFall = Position(was, now, 0f)
        } else if (!fell(now)) {
            beforeFall = null
        }
        position = Position(positionMs, now, speed)
    }

    /** How far the video is now; null with no video or no position yet. */
    fun current(now: Long): Playback? {
        val m = media ?: return null
        val at = beforeFall?.takeIf { fell(now) } ?: position ?: return null
        val end = m.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        return Playback(m.id, m.title, m.channelName, m.durationMs, at.now(now).coerceAtMost(end))
    }

    private fun fell(now: Long) = beforeFall?.let { now - it.at <= SETTLE_MS } == true

    /** The player stopped: the video stays where it is. */
    fun stop(now: Long) {
        position = position?.let { Position(it.now(now), now, 0f) }
    }

    /** The session ended at [now]. Gives how far its video was played. */
    fun end(now: Long): Playback? = media(null, now).also { position = null }

    private companion object {
        const val START_MS = 5_000L
        const val SETTLE_MS = 10_000L
    }
}
