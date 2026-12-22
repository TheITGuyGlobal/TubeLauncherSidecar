package com.biskyt.tubelaunchersidecar

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.biskyt.tubelaunchersidecar.core.Playback
import com.biskyt.tubelaunchersidecar.core.PlaybackTracker
import com.biskyt.tubelaunchersidecar.core.SmartTubeApp

/**
 * Follows SmartTube's player on this TV, through its media session. Android tells the app of each change, so nothing
 * runs between them. Android gives media sessions only to an app with notification access. The app reads no
 * notifications.
 */
class PlaybackListener : NotificationListenerService() {
    private val sessions by lazy { getSystemService(MediaSessionManager::class.java) }
    private val followed = mutableMapOf<MediaSession.Token, FollowedPlayer>()
    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }

    override fun onListenerConnected() {
        val self = ComponentName(this, PlaybackListener::class.java)
        try {
            sessions.addOnActiveSessionsChangedListener(onSessions, self)
            follow(sessions.getActiveSessions(self))
        } catch (_: SecurityException) {
            // The user took the access away at this moment: Android calls again when it is back.
        }
    }

    override fun onListenerDisconnected() = stop()

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }

    private fun stop() {
        sessions.removeOnActiveSessionsChangedListener(onSessions)
        follow(emptyList())
    }

    private fun follow(active: List<MediaController>) {
        val players = active.filter { it.packageName in SmartTubeApp.allPackages }.associateBy { it.sessionToken }
        (followed.keys - players.keys).forEach { followed.remove(it)?.end() }
        players.filterKeys { it !in followed }.forEach { (token, controller) ->
            followed[token] = FollowedPlayer(controller) { sidecar.played(it) }.also { it.start() }
        }
    }

    companion object {
        fun allowed(context: Context): Boolean = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
    }
}

/** One SmartTube player. It says how far a video was played at each pause, jump, change of video, and at the end. */
internal class FollowedPlayer(
    private val controller: MediaController,
    private val onPlayed: (Playback) -> Unit
) : MediaController.Callback() {
    private val tracker = PlaybackTracker()
    private var ended = false
    private var reported: Playback? = null

    fun start() {
        controller.registerCallback(this)
        onMetadataChanged(controller.metadata)
        onPlaybackStateChanged(controller.playbackState)
    }

    override fun onMetadataChanged(metadata: MediaMetadata?) {
        // SmartTube clears its session's video for a moment between two videos.
        val media = metadata?.media() ?: return
        report(tracker.media(media, SystemClock.elapsedRealtime()))
    }

    override fun onPlaybackStateChanged(state: PlaybackState?) {
        val now = SystemClock.elapsedRealtime()
        // A stopped player gives no position: the video stays where it was.
        if (state == null || state.state in noPosition) return tracker.stop(now)
        val at = state.lastPositionUpdateTime.takeIf { it in 1..now } ?: now
        tracker.position(state.position, if (state.state == PlaybackState.STATE_PLAYING) state.playbackSpeed else 0f, at)
        report(tracker.current(now))
    }

    override fun onSessionDestroyed() = end()

    fun end() {
        if (ended) return
        ended = true
        controller.unregisterCallback(this)
        report(tracker.end(SystemClock.elapsedRealtime()))
    }

    /** Tells only what is new: a paused player that closes did not play. */
    private fun report(playback: Playback?) {
        if (playback == null || playback == reported) return
        reported = playback
        onPlayed(playback)
    }

    private fun MediaMetadata.media(): PlaybackTracker.Media? {
        val id = getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.takeIf { it.isNotBlank() } ?: return null
        val title = getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: return null
        val length = getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0)
        return PlaybackTracker.Media(id, title, getString(MediaMetadata.METADATA_KEY_ARTIST), length)
    }

    private companion object {
        val noPosition = setOf(PlaybackState.STATE_NONE, PlaybackState.STATE_STOPPED, PlaybackState.STATE_ERROR)
    }
}
