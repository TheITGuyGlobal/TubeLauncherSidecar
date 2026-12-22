package com.biskyt.tubelaunchersidecar

import android.content.ContentUris
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.biskyt.tubelaunchersidecar.core.Account
import com.biskyt.tubelaunchersidecar.core.ClientData
import com.biskyt.tubelaunchersidecar.core.Library
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.core.SmartTubeApp
import com.biskyt.tubelaunchersidecar.core.Subscription
import com.biskyt.tubelaunchersidecar.core.Video
import com.biskyt.tubelaunchersidecar.core.YouTube
import com.biskyt.tubelaunchersidecar.testutil.FakeDownloads
import com.biskyt.tubelaunchersidecar.testutil.FakeTvProvider
import java.io.File
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    fun tearDown() {
        runBlocking { made.forEach { it.stop() } }
        server.shutdown()
    }

    private val feed get() = "<feed xmlns:yt=\"y\"><entry><yt:videoId>$video</yt:videoId><title>New one</title>" +
        "<link href=\"https://www.youtube.com/watch?v=$video\"/><published>${Instant.now().minusSeconds(60)}</published></entry></feed>"

    private val made = mutableListOf<Sidecar>()

    private fun sidecar(file: File = File(app.cacheDir, "s.json")) = Sidecar(
        Store(file),
        lazyOf(YouTube(OkHttpClient(), server.url("/").toString().trimEnd('/'))),
        WatchNext(app),
        BackupFiles(app),
        afterCloseMs = 0,
        settleMs = 200
    ).also { made += it }

    private val account = Account("r", ClientData("c", "s"), "Me")

    private suspend fun signedIn(sidecar: Sidecar) = sidecar.store.update {
        SavedState(account = account, subscriptions = listOf(channel), followed = setOf(channel.id))
    }

    private val watched = Video(video, "A video", null, "Garden Talk", 1_200_000, 300_000, lastWatchedAt = System.currentTimeMillis())

    @Test
    fun `a part-watched video goes to Watch Next, once for each change`() = runBlocking {
        val sidecar = sidecar()
        val start = SavedState(subscriptions = listOf(channel), followed = setOf(channel.id), videos = mapOf(video to watched))
        sidecar.change { _, _ -> start }.join()
        assertTrue("nothing with no sign-in", tv.rows.isEmpty())
        sidecar.change { s, _ -> s.copy(account = account) }.join()
        val row = tv.rows.values.single()
        assertEquals(
            listOf("Garden Talk", "A video", video, 300_000, 1_200_000),
            listOf("title", "episode_title", "internal_provider_id", "last_playback_position_millis", "duration_millis").map(row::get)
        )
        val writes = tv.writes
        sidecar.settings { it.copy(newDays = 3) }.join()
        assertEquals(writes, tv.writes)
        sidecar.change { s, now -> Library.remove(s, video, now) }.join()
        assertTrue(tv.rows.isEmpty())
    }

    @Test
    fun `steps in a row all count, and write the cards and the backup once`() = runBlocking {
        val sidecar = sidecar()
        signedIn(sidecar)
        sidecar.change { s, _ -> s.copy(videos = mapOf(video to watched)) }.join()
        val steps = List(4) { sidecar.settings { it.copy(newDays = it.newDays + 1) } }
        steps.joinAll()
        assertEquals(listOf(true, true, true, false), steps.map { it.isCancelled })
        assertEquals(11, sidecar.store.get().settings.newDays)
        assertEquals(11, sidecar.latestBackup()?.settings?.newDays)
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
        signedIn(sidecar)
        sidecar.refresh()
        val state = sidecar.store.get()
        assertEquals(listOf("Garden Talk", "New"), listOf("title", "episode_title").map(tv.rows.values.single()::get))
        assertNotNull(state.lastError)
        assertEquals("a server error does not sign out", account, state.account)
        val before = requests
        sidecar.refresh()
        assertEquals(before, requests)
    }

    @Test
    fun `an update with no sign-in takes the old cards away`() = runBlocking {
        val old = sidecar()
        signedIn(old)
        old.change { s, _ -> s.copy(videos = mapOf(video to watched)) }.join()
        assertEquals(1, tv.rows.size)
        old.store.update { it.copy(account = null) }
        old.refresh()
        assertTrue(tv.rows.isEmpty())
        assertEquals("YouTube is not asked", 0, requests)
    }

    @Test
    fun `a new sign-in keeps the chosen channels`() = runBlocking {
        val sidecar = sidecar()
        sidecar.store.update { SavedState(subscriptions = listOf(channel), followed = setOf(channel.id)) }
        sidecar.signIn("r", ClientData("c", "s"), null).join()
        assertTrue("the first update runs", sidecar.store.get().refreshedAt > 0)
        assertEquals(setOf(channel.id), sidecar.store.get().followed)
    }

    @Test
    fun `YouTube is asked for the history when SmartTube's player closes`() = runBlocking {
        val sidecar = sidecar()
        sidecar.playerClosed()
        signedIn(sidecar)
        sidecar.playerClosed()
        withTimeout(10_000) { while (sidecar.store.get().lastError == null) delay(20) }
        assertTrue(requests > 0)
    }

    @Test
    fun `a refresh makes a backup, which a new install restores`() = runBlocking {
        val first = sidecar()
        signedIn(first)
        first.refresh()
        val backup = requireNotNull(first.latestBackup())
        first.change { s, _ -> Library.signOut(s) }.join()
        first.refresh(force = true)
        assertEquals("a sign-out does not touch the backup", backup, first.latestBackup())
        first.signIn("r2", ClientData("c", "s"), null).join()
        assertEquals("a new sign-in with no channels does not touch it", backup, first.latestBackup())
        val second = sidecar(File(app.cacheDir, "new.json"))
        second.restore(backup).join()
        assertEquals(account to setOf(channel.id), second.store.get().run { this.account to followed })
        assertEquals(1, tv.rows.size)
    }

    @Test
    fun `a copy goes to Download, and only the newest five stay`() = runBlocking {
        val downloads = FakeDownloads.install()
        (1..5).forEach { downloads.names[100L + it] = "tubelaunchersidecar-backup-2020-01-0$it.json" }
        val sidecar = sidecar()
        signedIn(sidecar)
        repeat(2) { sidecar.backUp() }
        assertEquals(5, downloads.names.size)
        assertTrue(101L !in downloads.names && 102L in downloads.names)
        val copy = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, 1)
        assertEquals(sidecar.latestBackup(), sidecar.readBackup(copy))
    }

    @Test
    fun `the state is read again after a restart, and a broken file does not stop the app`() = runBlocking {
        val file = File(app.cacheDir, "again.json")
        val saved = Store(file).update { it.copy(videos = mapOf(video to watched)) }
        assertEquals(saved, Store(file).get())
        file.writeText("{broken")
        assertEquals(SavedState(), Store(file).get())
    }

    @Test
    fun `a player counts as closed when it is gone, and not when another opens`() {
        var closed = 0
        val watch = PlayerWatch { closed++ }
        watch.players(emptySet())
        watch.players(setOf("a"))
        watch.players(setOf("a", "b"))
        assertEquals(0, closed)
        watch.players(setOf("b"))
        watch.players(setOf("b"))
        assertEquals(1, closed)
    }
}
