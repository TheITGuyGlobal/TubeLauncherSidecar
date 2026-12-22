package com.biskyt.tubelaunchersidecar.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.biskyt.tubelaunchersidecar.BuildConfig
import com.biskyt.tubelaunchersidecar.PlaybackListener
import com.biskyt.tubelaunchersidecar.RefreshWorker
import com.biskyt.tubelaunchersidecar.Sidecar
import com.biskyt.tubelaunchersidecar.SmartTube
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.hideSystemBars
import com.biskyt.tubelaunchersidecar.sidecar
import com.biskyt.tubelaunchersidecar.ui.common.LocalTouch
import com.biskyt.tubelaunchersidecar.ui.common.Muted
import com.biskyt.tubelaunchersidecar.ui.common.SectionTitle
import com.biskyt.tubelaunchersidecar.ui.common.SettingRow
import com.biskyt.tubelaunchersidecar.ui.common.Toggle
import com.biskyt.tubelaunchersidecar.ui.common.rememberFirstFocus
import com.biskyt.tubelaunchersidecar.ui.theme.LauncherTheme
import com.biskyt.tubelaunchersidecar.ui.theme.Palette

/** The app's settings: its only screen of its own. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RefreshWorker.hourly(this)
        setContent {
            LauncherTheme(ACCENT) {
                if (LocalTouch.current) window.hideSystemBars()
                SettingsScreen(sidecar)
            }
        }
    }
}

/** Coral, one of MyTVLauncher's own accent colours. */
internal const val ACCENT = 0xFFF2766B.toInt()

private enum class Panel { SIGN_IN, SIGN_OUT, CHANNELS, ACCESS }

private val dayChoices = listOf(3, 7, 14, 30)
private val newChoices = listOf(1, 3, 5, 10)
private val partChoices = listOf(5, 10, 20)

private fun List<Int>.after(value: Int) = firstOrNull { it > value } ?: first()

private fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

@Composable
fun SettingsScreen(sidecar: Sidecar) {
    val saved by sidecar.store.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { sidecar.store.get() }
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    val state = saved
    Box(Modifier.fillMaxSize().background(Palette.background), contentAlignment = Alignment.TopCenter) {
        if (state != null) SettingsList(sidecar, state) { panel = it }
    }
    if (state == null) return
    val close = { panel = null }
    when (panel) {
        Panel.SIGN_IN -> SignInPanel(sidecar, close)
        Panel.SIGN_OUT -> SignOutPanel(sidecar, state, close)
        Panel.CHANNELS -> ChannelsPanel(sidecar, state, close)
        Panel.ACCESS -> AccessPanel(close)
        null -> Unit
    }
}

@Composable
private fun SettingsList(sidecar: Sidecar, state: SavedState, open: (Panel) -> Unit) {
    Column(
        Modifier.widthIn(max = 860.dp).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 40.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Tube Launcher Sidecar", style = MaterialTheme.typography.headlineLarge)
        Muted("Version ${BuildConfig.VERSION_NAME}", Modifier.padding(bottom = 14.dp))
        SmartTubeRows(sidecar, state, open)
        YouTubeRows(sidecar, state, open)
        CardRows(sidecar, state)
    }
}

@Composable
private fun SmartTubeRows(sidecar: Sidecar, state: SavedState, open: (Panel) -> Unit) {
    val context = LocalContext.current
    val app = state.settings.app
    // Looked up again on each return to the app: the user can change both outside it.
    var installed by remember { mutableStateOf(true) }
    var allowed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(app) {
        installed = SmartTube.installed(context, app) != null
        allowed = PlaybackListener.allowed(context)
        onPauseOrDispose { }
    }
    SectionTitle("SmartTube")
    SettingRow(
        "Open videos in",
        if (installed) "Press OK to change to ${app.next().label}." else "${app.label} is not installed on this TV.",
        { sidecar.settings { it.copy(app = app.next()) } },
        rememberFirstFocus()
    ) { Text(app.label) }
    SettingRow(
        "Follow SmartTube's player",
        "Needs notification access. The app reads no notifications.",
        { if (!openNotificationAccess(context)) open(Panel.ACCESS) }
    ) { Toggle(allowed) }
}

@Composable
private fun YouTubeRows(sidecar: Sidecar, state: SavedState, open: (Panel) -> Unit) {
    val account = state.account
    SectionTitle("YouTube", Modifier.padding(top = 18.dp))
    SettingRow(
        "Account",
        "For your subscriptions, and for videos that you watch on other devices.",
        { open(if (account == null) Panel.SIGN_IN else Panel.SIGN_OUT) }
    ) { Text(if (account == null) "Not signed in" else account.name ?: "Signed in") }
    SettingRow(
        "Channels for new videos",
        if (state.subscriptions.isEmpty()) "Sign in first." else "Only these channels add new videos to Continue watching.",
        { open(if (state.subscriptions.isEmpty() && account == null) Panel.SIGN_IN else Panel.CHANNELS) }
    ) { Text("${state.subscriptions.count { it.id in state.followed }} of ${state.subscriptions.size}") }
    if (account?.name != null) {
        SettingRow(
            "Use this account in SmartTube",
            "SmartTube changes to its account with the name ${account.name} when a card opens.",
            { sidecar.settings { it.copy(selectAccount = !it.selectAccount) } }
        ) { Toggle(state.settings.selectAccount) }
    }
}

@Composable
private fun CardRows(sidecar: Sidecar, state: SavedState) {
    val s = state.settings
    val refreshing by sidecar.refreshing.collectAsStateWithLifecycle()
    SectionTitle("Continue watching", Modifier.padding(top = 18.dp))
    SettingRow("New videos stay for", null, { sidecar.settings { it.copy(newDays = dayChoices.after(it.newDays)) } }) {
        Text(count(s.newDays, "day"))
    }
    SettingRow("New videos from each channel", null, { sidecar.settings { it.copy(newPerChannel = newChoices.after(it.newPerChannel)) } }) {
        Text("At most ${s.newPerChannel}")
    }
    SettingRow("Part-watched videos", null, { sidecar.settings { it.copy(partWatched = partChoices.after(it.partWatched)) } }) {
        Text("At most ${s.partWatched}")
    }
    SettingRow("Update now", state.lastError?.let { "The last update had a problem: $it" }, { sidecar.startRefresh(force = true) }) {
        Text(
            when {
                refreshing -> "Updating…"
                state.refreshedAt == 0L -> "Never updated"
                else -> DateUtils.getRelativeTimeSpanString(state.refreshedAt).toString()
            }
        )
    }
}

/** Opens Android's notification access page for this app, else its list of all apps. False if the TV has neither. */
private fun openNotificationAccess(context: Context): Boolean {
    val list = Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    val own = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val listener = ComponentName(context, PlaybackListener::class.java).flattenToString()
        Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(AndroidSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener)
    } else {
        null
    }
    return listOfNotNull(own, list).any {
        try {
            context.startActivity(it)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
