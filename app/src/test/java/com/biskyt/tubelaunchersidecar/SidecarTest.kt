package com.biskyt.tubelaunchersidecar

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.biskyt.tubelaunchersidecar.core.Account
import com.biskyt.tubelaunchersidecar.core.ClientData
import com.biskyt.tubelaunchersidecar.core.Library
import com.biskyt.tubelaunchersidecar.core.Playback
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.core.SmartTubeApp
import com.biskyt.tubelaunchersidecar.core.Subscription
import com.biskyt.tubelaunchersidecar.core.YouTube
import com.biskyt.tubelaunchersidecar.testutil.FakeTvProvider
import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
class SidecarTest {
    private val app = ApplicationProvider.getApplicationContext<SidecarApp>()
    private val video = "aaaaaaaaaaa"
    private val channel = Subscription("UC" + "a".repeat(22), "Garden Talk")
    private val server = MockWebServer()
    private var requests = 0
    private lateinit var tv: FakeTvProvider

    @Before
    fun setUp() {
        tv = FakeTvProvider.install()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests++
                return if (request.path.orEmpty().startsWith("/feeds")) {
                    MockResponse().setBody(feed)
                } else {
                    MockResponse().setResponseCode(500)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private val feed get() = "<feed xmlns:yt=\"y\"><entry><yt:videoId>$video</yt:videoId><title>New one</title>" +
        "<link href=\"https://www.youtube.com/watch?v=$video\"/><published>${Instant.now().minusSeconds(60)}</published></entry></feed>"

    private fun sidecar(file: File = File(app.cacheDir, "s.json")) =
        Sidecar(Store(file), lazyOf(YouTube(OkHttpClient(), server.url("/").toString().trimEnd('/'))), WatchNext(app))

    private fun playback(minutes: Long) = Playback(video, "A video", "Garden Talk", 1_200_000, minutes * 60_000)

    @Test
    fun `playback goes to Watch Next, once for each change`() = runBlocking {
        val sidecar = sidecar()
        sidecar.played(playback(5)).join()
        val row = tv.rows.values.single()
        assertEquals(
            listOf("A video", "Garden Talk", video, 300_000, 1_200_000),
            listOf("title", "episode_title", "internal_provider_id", "last_playback_position_millis", "duration_millis").map(row::get)
        )
        val writes = tv.writes
        sidecar.settings { it.copy(newDays = 3) }.join()
        assertEquals(writes, tv.writes)
        sidecar.change { s, now -> Library.remove(s, video, now) }.join()
        assertTrue(tv.rows.isEmpty())
    }

    @Test
    fun `a card opens its video in SmartTube beta, and says if it is missing`() {
        val card = Intent.parseUri(PlayActivity.intent(app, video).toUri(Intent.URI_INTENT_SCHEME), Intent.URI_INTENT_SCHEME)
        assertEquals(PlayActivity::class.java.name, card.component?.className)
        Robolectric.buildActivity(PlayActivity::class.java, card).create()
        assertEquals("SmartTube beta is not installed", ShadowToast.getTextOfLatestToast())
        val beta = SmartTubeApp.BETA.packages.first()
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(beta)
        @Suppress("DEPRECATION")
        shadowOf(app.packageManager).addResolveInfoForIntent(
            launch,
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = beta
                    name = "Main"
                }
            }
        )
        assertTrue(Robolectric.buildActivity(PlayActivity::class.java, card).create().get().isFinishing)
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(beta to "https://www.youtube.com/watch?v=$video", opened.`package` to opened.dataString)
        assertNull(opened.getStringExtra("account_name"))
    }

    @Test
    fun `a refresh reads the followed channels though the history fails, and not again at once`() = runBlocking {
        val sidecar = sidecar()
        val account = Account("r", ClientData("c", "s"), "Me")
        sidecar.store.update { SavedState(account = account, subscriptions = listOf(channel), followed = setOf(channel.id)) }
        sidecar.refresh()
        val state = sidecar.store.get()
        assertEquals("New · Garden Talk", tv.rows.values.single().get("episode_title"))
        assertNotNull(state.lastError)
        assertEquals("a server error does not sign out", account, state.account)
        val before = requests
        sidecar.refresh()
        assertEquals(before, requests)
    }

    @Test
    fun `a new sign-in keeps the chosen channels`() = runBlocking {
        val sidecar = sidecar()
        sidecar.store.update { SavedState(subscriptions = listOf(channel), followed = setOf(channel.id)) }
        sidecar.signIn("r", ClientData("c", "s"), null)
        assertEquals(setOf(channel.id), sidecar.store.get().followed)
    }

    @Test
    fun `the state is read again after a restart, and a broken file does not stop the app`() = runBlocking {
        val file = File(app.cacheDir, "again.json")
        val saved = Store(file).update { Library.played(it, playback(5), 1_000) }
        assertEquals(saved, Store(file).get())
        file.writeText("{broken")
        assertEquals(SavedState(), Store(file).get())
    }

    @Test
    fun `SmartTube's player gives its video and place`() {
        val session = MediaSession(app, "SmartTube")
        val played = mutableListOf<Playback>()
        val controller = session.controller
        shadowOf(controller).setMetadata(
            MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_MEDIA_ID, video)
                .putString(MediaMetadata.METADATA_KEY_TITLE, "A video").putString(MediaMetadata.METADATA_KEY_ARTIST, "Garden Talk")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 1_200_000).build()
        )
        val player = FollowedPlayer(controller) { played += it }
        player.start()
        assertTrue(played.isEmpty())
        player.onPlaybackStateChanged(state(PlaybackState.STATE_PLAYING, 300_000))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(60))
        player.onPlaybackStateChanged(state(PlaybackState.STATE_STOPPED, 0))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(30))
        player.onSessionDestroyed()
        assertEquals(Playback(video, "A video", "Garden Talk", 1_200_000, 360_000), played.last())
        val count = played.size
        player.end()
        assertEquals(count, played.size)
    }

    private fun state(state: Int, position: Long) =
        PlaybackState.Builder().setState(state, position, 1f, SystemClock.elapsedRealtime()).build()
}
