package com.biskyt.tubelaunchersidecar

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.requestFocus
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.biskyt.tubelaunchersidecar.core.Account
import com.biskyt.tubelaunchersidecar.core.Backup
import com.biskyt.tubelaunchersidecar.core.ClientData
import com.biskyt.tubelaunchersidecar.core.Library
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.core.SignInCode
import com.biskyt.tubelaunchersidecar.core.SmartTubeApp
import com.biskyt.tubelaunchersidecar.core.Subscription
import com.biskyt.tubelaunchersidecar.core.Video
import com.biskyt.tubelaunchersidecar.testutil.FakeTvProvider
import com.biskyt.tubelaunchersidecar.testutil.createUiEmptyComposeRule
import com.biskyt.tubelaunchersidecar.testutil.focusedText
import com.biskyt.tubelaunchersidecar.testutil.lookUpNioClasses
import com.biskyt.tubelaunchersidecar.testutil.sendKey
import com.biskyt.tubelaunchersidecar.testutil.stopMainThreadEffects
import com.biskyt.tubelaunchersidecar.testutil.topRoot
import com.biskyt.tubelaunchersidecar.testutil.waitAdvancingClock
import com.biskyt.tubelaunchersidecar.testutil.waitForText
import com.biskyt.tubelaunchersidecar.ui.ACCENT
import com.biskyt.tubelaunchersidecar.ui.ItemOptionsActivity
import com.biskyt.tubelaunchersidecar.ui.MainActivity
import com.biskyt.tubelaunchersidecar.ui.SignInPage
import com.biskyt.tubelaunchersidecar.ui.SignInStep
import com.biskyt.tubelaunchersidecar.ui.theme.LauncherTheme
import com.biskyt.tubelaunchersidecar.ui.theme.Palette
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real screens on a TV's size. recordRoborazziDebug saves their pictures in app/screenshots. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rGB-w960dp-h540dp-xhdpi")
class ScreensTest {
    @get:Rule val compose = createUiEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<SidecarApp>()
    private val video = "aaaaaaaaaaa"
    private val channels = listOf("Garden Talk", "Night Sky", "Slow Trains").mapIndexed { i, name ->
        Subscription("UC" + "$i".repeat(22), name)
    }
    private val state get() = app.sidecar.store.state.value

    @Before
    fun setUp() {
        lookUpNioClasses()
        FakeTvProvider.install()
        val account = Account("r", ClientData("c", "s"), "Living room")
        val start = SavedState(account = account, subscriptions = channels, followed = setOf(channels[1].id))
        val part =
            Video(
                video,
                "How to prune roses",
                channels[0].id,
                "Garden Talk",
                1_200_000,
                300_000,
                lastWatchedAt = System.currentTimeMillis()
            )
        runBlocking { app.sidecar.store.update { start.copy(videos = mapOf(video to part)) } }
    }

    @After
    fun tearDown() = stopMainThreadEffects()

    private fun press(text: String) {
        compose.waitForText(text)
        compose.onNodeWithText(text, substring = true).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun picture(name: String) = compose.topRoot().captureRoboImage("screenshots/$name.png")

    private fun options(key: String) = ActivityScenario.launch<ItemOptionsActivity>(
        Intent(app, ItemOptionsActivity::class.java).putExtra(ItemOptionsActivity.EXTRA_KEY, key)
    )

    private fun finished(scenario: ActivityScenario<ItemOptionsActivity>): Boolean {
        if (scenario.state == Lifecycle.State.DESTROYED) return true
        var finishing = false
        scenario.onActivity { finishing = it.isFinishing }
        return finishing
    }

    @Test
    fun `settings change the SmartTube version and the followed channels`() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitForText("Open videos in")
            compose.waitAdvancingClock { "Open videos in" in compose.focusedText() }
            picture("settings")
            press("Open videos in")
            compose.waitAdvancingClock { state?.settings?.app == SmartTubeApp.STABLE }
            press("Channels")
            compose.waitForText("Continue watching shows part-watched")
            compose.waitAdvancingClock { "Night Sky" in compose.focusedText() }
            picture("channels")
            press("Slow Trains")
            compose.waitAdvancingClock { state?.followed == setOf(channels[1].id, channels[2].id) }
        }
    }

    @Test
    fun `Left and Right step a number by 1, and stop at its ends`() {
        val days = { state?.settings?.newDays }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitForText("New videos stay for")
            compose.onNodeWithText("New videos stay for", substring = true).performScrollTo().requestFocus()
            compose.waitAdvancingClock { "7 days" in compose.focusedText() }
            compose.sendKey(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN)
            compose.waitForText("◀ 8 days ▶")
            compose.sendKey(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN)
            compose.waitForText("◀ 7 days ▶")
            // Held: one step for each three repeats.
            repeat(30) { compose.sendKey(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN, it) }
            compose.waitAdvancingClock { days() == 1 }
            compose.waitForText("◀ 1 day ▶")
            runBlocking { app.sidecar.store.update { it.copy(settings = it.settings.copy(newDays = 30)) } }
            compose.waitForText("◀ 30 days ▶")
            press("New videos stay for")
            compose.waitForText("◀ 1 day ▶")
        }
    }

    @Test
    fun `the app shows only the sign-in until there is an account`() {
        runBlocking { app.sidecar.store.update { Library.signOut(it) } }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitForText("Sign in to YouTube")
            assertEquals(0, compose.onAllNodes(hasText("Open videos in")).fetchSemanticsNodes(false).size)
            compose.waitAdvancingClock { "Get a new code" in compose.focusedText() }
            press("Restore a backup")
            compose.waitForText("Choose a file")
        }
    }

    @Test
    fun `an opened backup is offered once, and then another can be chosen`() {
        val file = File(app.cacheDir, "opened.json").apply { writeText(Backup.of(state!!, 1)!!.toJson()) }
        val intent = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.fromFile(file))
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitForText("channels: 1")
            press("Cancel")
            press("Restore a backup")
            compose.waitForText("Choose a file")
        }
    }

    @Test
    fun `the sign-in shows a QR code`() {
        val code = SignInCode("ABC-DEF-GHI", "https://www.google.com/device", "d", 5_000, 60_000, ClientData("c", "s"))
        assertEquals("https://www.google.com/device?user_code=ABC-DEF-GHI", code.qrUrl)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    LauncherTheme(ACCENT) {
                        Box(Modifier.fillMaxSize().background(Palette.background)) {
                            SignInPage(SignInStep.Code(code), null, {}, {}, {})
                        }
                    }
                }
            }
            compose.waitForText("ABC-DEF-GHI")
            picture("sign-in")
        }
    }

    @Test
    fun `a card's options follow its channel`() {
        options(video).use {
            compose.waitForText("How to prune roses")
            compose.waitAdvancingClock { "Resume" in compose.focusedText() }
            picture("options")
            press("Show videos from this channel")
            compose.waitAdvancingClock { channels[0].id in state?.followed.orEmpty() }
        }
    }

    @Test
    fun `a card's options remove it`() {
        options(video).use {
            press("Remove from Continue watching")
            compose.waitAdvancingClock { (state?.videos?.get(video)?.removedAt ?: 0) > 0 }
        }
    }

    @Test
    fun `an unknown card closes its options`() {
        options("bbbbbbbbbbb").use { scenario ->
            compose.waitAdvancingClock { finished(scenario) }
            assertEquals(0, compose.onAllNodes(hasText("Resume")).fetchSemanticsNodes(false).size)
        }
    }
}
