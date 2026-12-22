package com.biskyt.tubelaunchersidecar

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.biskyt.tubelaunchersidecar.core.SmartTubeApp

/**
 * Notices that SmartTube's player closed, so that the app can ask YouTube for the progress. Android tells it, so
 * nothing runs or waits before that. (Usage access gives no such call: the app would have to look again and again.)
 * Android tells of players only with notification access. The app reads no notifications.
 */
class PlaybackListener : NotificationListenerService() {
    private val sessions by lazy { getSystemService(MediaSessionManager::class.java) }
    private val watch = PlayerWatch { sidecar.playerClosed() }
    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { look(it.orEmpty()) }

    override fun onListenerConnected() {
        val self = ComponentName(this, PlaybackListener::class.java)
        try {
            sessions.addOnActiveSessionsChangedListener(onSessions, self)
            look(sessions.getActiveSessions(self))
        } catch (_: SecurityException) {
            // The user took the access away at this moment: Android calls again when it is back.
        }
    }

    override fun onListenerDisconnected() = sessions.removeOnActiveSessionsChangedListener(onSessions)

    override fun onDestroy() {
        sessions.removeOnActiveSessionsChangedListener(onSessions)
        super.onDestroy()
    }

    private fun look(active: List<MediaController>) =
        watch.players(active.filter { it.packageName in SmartTubeApp.allPackages }.map { it.sessionToken }.toSet())

    companion object {
        fun allowed(context: Context): Boolean = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
    }
}

/** Calls [onClosed] when a player that was there is gone. */
internal class PlayerWatch(private val onClosed: () -> Unit) {
    private var open = emptySet<Any>()

    fun players(now: Set<Any>) {
        val closed = (open - now).isNotEmpty()
        open = now
        if (closed) onClosed()
    }
}
