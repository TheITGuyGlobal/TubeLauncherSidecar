package com.biskyt.tubelaunchersidecar

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.biskyt.tubelaunchersidecar.core.Account
import com.biskyt.tubelaunchersidecar.core.ClientData
import com.biskyt.tubelaunchersidecar.core.Library
import com.biskyt.tubelaunchersidecar.core.Playback
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.core.SmartTubeApp
import com.biskyt.tubelaunchersidecar.core.Subscription
import com.biskyt.tubelaunchersidecar.testutil.FakeTvProvider
import com.biskyt.tubelaunchersidecar.testutil.createUiEmptyComposeRule
import com.biskyt.tubelaunchersidecar.testutil.focusedText
import com.biskyt.tubelaunchersidecar.testutil.lookUpNioClasses
import com.biskyt.tubelaunchersidecar.testutil.stopMainThreadEffects
import com.biskyt.tubelaunchersidecar.testutil.topRoot
import com.biskyt.tubelaunchersidecar.testutil.waitAdvancingClock
import com.biskyt.tubelaunchersidecar.testutil.waitForText
import com.biskyt.tubelaunchersidecar.ui.ItemOptionsActivity
import com.biskyt.tubelaunchersidecar.ui.MainActivity
import com.github.takahirom.roborazzi.captureRoboImage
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
        val played = Library.played(
            start,
            Playback(video, "How to prune roses", "Garden Talk", 1_200_000, 300_000),
            System.currentTimeMillis()
        )
        runBlocking { app.sidecar.store.update { played } }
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
            press("Channels for new videos")
            compose.waitForText("OK turns a channel on or off.")
            compose.waitAdvancingClock { "Night Sky" in compose.focusedText() }
            picture("channels")
            press("Slow Trains")
            compose.waitAdvancingClock { state?.followed == setOf(channels[1].id, channels[2].id) }
        }
    }

    @Test
    fun `a card's options follow its channel`() {
        options(video).use {
            compose.waitForText("How to prune roses")
            compose.waitAdvancingClock { "Resume" in compose.focusedText() }
            picture("options")
            press("Show new videos from this channel")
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
