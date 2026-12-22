package com.biskyt.tubelaunchersidecar.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.biskyt.tubelaunchersidecar.BackupFiles
import com.biskyt.tubelaunchersidecar.BuildConfig
import com.biskyt.tubelaunchersidecar.PlaybackListener
import com.biskyt.tubelaunchersidecar.RefreshWorker
import com.biskyt.tubelaunchersidecar.Sidecar
import com.biskyt.tubelaunchersidecar.SmartTube
import com.biskyt.tubelaunchersidecar.core.Backup
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.hideSystemBars
import com.biskyt.tubelaunchersidecar.say
import com.biskyt.tubelaunchersidecar.sidecar
import com.biskyt.tubelaunchersidecar.ui.common.LocalTouch
import com.biskyt.tubelaunchersidecar.ui.common.Muted
import com.biskyt.tubelaunchersidecar.ui.common.SectionTitle
import com.biskyt.tubelaunchersidecar.ui.common.SettingRow
import com.biskyt.tubelaunchersidecar.ui.common.Toggle
import com.biskyt.tubelaunchersidecar.ui.common.rememberFirstFocus
import com.biskyt.tubelaunchersidecar.ui.theme.LauncherTheme
import com.biskyt.tubelaunchersidecar.ui.theme.Palette
import java.io.IOException
import kotlinx.coroutines.launch

/** The app's settings: its only screen of its own. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Another version of the app can have saved a panel that this one does not know: reading it would crash.
        super.onCreate(savedInstanceState?.takeIf { it.getInt(SAVED_BY) == BuildConfig.VERSION_CODE })
        RefreshWorker.hourly(this)
        setContent {
            LauncherTheme(ACCENT) {
                if (LocalTouch.current) window.hideSystemBars()
                SidecarScreen(sidecar, remember { openedFile(intent) })
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(SAVED_BY, BuildConfig.VERSION_CODE)
    }

    internal companion object {
        const val SAVED_BY = "saved by version"
    }
}

/** A backup that a file manager opens with the app. */
private fun openedFile(intent: Intent): Uri? = when (intent.action) {
    Intent.ACTION_VIEW -> intent.data
    Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
    else -> null
}

/** Coral, one of MyTVLauncher's own accent colours. */
internal const val ACCENT = 0xFFF2766B.toInt()

private enum class Panel { SIGN_OUT, CHANNELS, ACCESS, RESTORE }

private val dayChoices = listOf(3, 7, 14, 30)
private val newChoices = listOf(1, 3, 5, 10)
private val partChoices = listOf(5, 10, 20)
private val startChoices = listOf(1, 2, 5, 10)

private fun List<Int>.after(value: Int) = firstOrNull { it > value } ?: first()

private fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/** The sign-in, then the settings. [file] is a backup to restore. */
@Composable
fun SidecarScreen(sidecar: Sidecar, file: Uri? = null) {
    val saved by sidecar.store.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { sidecar.store.get() }
    var opened by remember { mutableStateOf(file) }
    var panel by rememberSaveable { mutableStateOf(if (file != null) Panel.RESTORE else null) }
    val state = saved
    Box(Modifier.fillMaxSize().background(Palette.background), contentAlignment = Alignment.TopCenter) {
        when {
            state == null -> Unit
            state.account == null -> SignInScreen(sidecar, state.lastError) { panel = Panel.RESTORE }
            else -> SettingsList(sidecar, state) { panel = it }
        }
    }
    if (state == null) return
    val close = {
        panel = null
        opened = null
    }
    when (panel) {
        Panel.SIGN_OUT -> SignOutPanel(sidecar, state, close)
        Panel.CHANNELS -> ChannelsPanel(sidecar, state, close)
        Panel.ACCESS -> AccessPanel("adb shell cmd notification allow_listener ${listener(LocalContext.current)}", close)
        Panel.RESTORE -> RestorePanel(sidecar, opened, close)
        null -> Unit
    }
}

private fun listener(context: Context) = ComponentName(context, PlaybackListener::class.java).flattenToString()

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
        BackupRows(sidecar, state, open)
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
        "Update when SmartTube closes",
        "Android tells the app only with notification access. The app reads no notifications.",
        { if (!openNotificationAccess(context)) open(Panel.ACCESS) }
    ) { Toggle(allowed) }
}

@Composable
private fun YouTubeRows(sidecar: Sidecar, state: SavedState, open: (Panel) -> Unit) {
    val name = state.account?.name
    SectionTitle("YouTube", Modifier.padding(top = 18.dp))
    SettingRow(
        "Channels",
        "Only videos from these channels show in Continue watching.",
        { open(Panel.CHANNELS) }
    ) { Text("${state.subscriptions.count { it.id in state.followed }} of ${state.subscriptions.size}") }
    if (name != null) {
        SettingRow(
            "Use this account in SmartTube",
            "SmartTube changes to its account with the name $name when a card opens.",
            { sidecar.settings { it.copy(selectAccount = !it.selectAccount) } }
        ) { Toggle(state.settings.selectAccount) }
    }
    SettingRow("Sign out", null, { open(Panel.SIGN_OUT) }) { Text(name ?: "Signed in") }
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
    SettingRow(
        "First update after the TV starts",
        "The app does nothing before this, so that the TV starts fast.",
        { sidecar.settings { it.copy(startDelayMinutes = startChoices.after(it.startDelayMinutes)) } }
    ) { Text("After ${count(s.startDelayMinutes, "minute")}") }
    SettingRow("Update now", state.lastError?.let { "The last update had a problem: $it" }, { sidecar.startRefresh(force = true) }) {
        Text(
            when {
                refreshing -> "Updating…"
                state.refreshedAt == 0L -> "Never updated"
                else -> ago(state.refreshedAt)
            }
        )
    }
}

@Composable
private fun BackupRows(sidecar: Sidecar, state: SavedState, open: (Panel) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var made by remember { mutableIntStateOf(0) }
    val last by produceState<Backup?>(null, made, state) { value = sidecar.latestBackup() }
    SectionTitle("Backup", Modifier.padding(top = 18.dp))
    SettingRow(
        "Back up now",
        "Your settings, account and channels, in ${BackupFiles.FOLDER}. The file holds your sign-in: do not share it.",
        {
            scope.launch {
                val problem = try {
                    sidecar.backUp()
                    null
                } catch (e: IOException) {
                    e.message
                }
                made++
                context.say(problem ?: "The backup is made")
            }
        }
    ) { Text(last?.let { ago(it.madeAt) } ?: "No backup yet") }
    SettingRow(
        "Automatic backup",
        "After a change. Android also keeps the latest in your Google account, if the TV's backup is on.",
        { sidecar.settings { it.copy(autoBackup = !it.autoBackup) } }
    ) { Toggle(state.settings.autoBackup) }
    SettingRow("Restore a backup", null, { open(Panel.RESTORE) })
}

/** Opens Android's notification access page for this app, else its list of all apps. False if the TV has neither. */
private fun openNotificationAccess(context: Context): Boolean {
    val list = Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    val own = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(AndroidSettings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener(context))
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
