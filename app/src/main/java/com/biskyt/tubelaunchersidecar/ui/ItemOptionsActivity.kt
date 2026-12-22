package com.biskyt.tubelaunchersidecar.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.lifecycleScope
import com.biskyt.tubelaunchersidecar.SmartTube
import com.biskyt.tubelaunchersidecar.core.Library
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.core.Video
import com.biskyt.tubelaunchersidecar.say
import com.biskyt.tubelaunchersidecar.sidecar
import com.biskyt.tubelaunchersidecar.ui.common.BoardOption
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanel
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanelSubtitle
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanelTitle
import com.biskyt.tubelaunchersidecar.ui.common.rememberFirstFocus
import com.biskyt.tubelaunchersidecar.ui.theme.LauncherTheme
import java.io.IOException
import kotlinx.coroutines.launch

/**
 * A card's options, over MyTVLauncher. The launcher sends "<applicationId>.action.ITEM_OPTIONS" with the card's key (the
 * video's id) in [EXTRA_KEY]. All the options are read from the app's own file, so the panel never waits for YouTube.
 */
class ItemOptionsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_KEY)
        setContent {
            LauncherTheme(ACCENT) {
                val state by produceState<SavedState?>(null) { value = sidecar.store.get() }
                state?.let { s ->
                    val video = s.videos[id]
                    // A card that the app no longer knows: the next update takes it away.
                    if (video == null) LaunchedEffect(Unit) { finish() } else Options(s, video)
                }
            }
        }
    }

    @Composable
    private fun Options(state: SavedState, video: Video) = BoardPanel(::finish) {
        BoardPanelTitle(video.title, small = true)
        video.channelName?.let { BoardPanelSubtitle(it) }
        val started = video.positionMs > 0 && !video.watched
        BoardOption(if (started) "Resume" else "Play", modifier = rememberFirstFocus()) { open(state, SmartTube.video(video.id)) }
        if (started) BoardOption("Play from start") { open(state, SmartTube.video(video.id, fromStart = true)) }
        BoardOption("Open channel") { openChannel(state, video) }
        val channel = state.channelIdOf(video)
        val on = channel in state.followed
        // Also for a chosen channel that is no longer a subscription: Settings does not list it.
        if (channel != null && (on || state.subscriptions.any { it.id == channel })) {
            BoardOption(if (on) "Do not show videos from this channel" else "Show videos from this channel") {
                sidecar.change { s, _ -> Library.follow(s, channel, !on) }
                if (!on) sidecar.startFeeds(setOf(channel))
                finish()
            }
        }
        BoardOption("Mark as watched", "In Continue watching only. YouTube is not told.") {
            sidecar.change { s, now -> Library.markWatched(s, video.id, now) }
            finish()
        }
        BoardOption("Remove from Continue watching") {
            sidecar.change { s, now -> Library.remove(s, video.id, now) }
            finish()
        }
        BoardOption("Sidecar settings") {
            startActivity(Intent(this@ItemOptionsActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
    }

    private fun open(state: SavedState, url: String) {
        SmartTube.open(this, state, url)
        finish()
    }

    /** SmartTube's player does not say which channel a video is from. So for some videos, YouTube is asked now. */
    private fun openChannel(state: SavedState, video: Video) {
        state.channelIdOf(video)?.let { return open(state, SmartTube.channel(it)) }
        lifecycleScope.launch {
            val address = try {
                sidecar.youTube.channelAddress(video.id)
            } catch (_: IOException) {
                null
            }
            if (address != null) open(state, address) else say("YouTube did not give the channel")
        }
    }

    companion object {
        const val EXTRA_KEY = "key"
    }
}
