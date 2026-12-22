package com.biskyt.tubelaunchersidecar.ui

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.biskyt.tubelaunchersidecar.BackupFiles
import com.biskyt.tubelaunchersidecar.Sidecar
import com.biskyt.tubelaunchersidecar.TvRows
import com.biskyt.tubelaunchersidecar.core.Backup
import com.biskyt.tubelaunchersidecar.core.Library
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.core.SmartTubeApp
import com.biskyt.tubelaunchersidecar.say
import com.biskyt.tubelaunchersidecar.ui.common.BoardHelpText
import com.biskyt.tubelaunchersidecar.ui.common.BoardOption
import com.biskyt.tubelaunchersidecar.ui.common.BoardOptionText
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanel
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanelGap
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanelSubtitle
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanelText
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanelTitle
import com.biskyt.tubelaunchersidecar.ui.common.BoardRow
import com.biskyt.tubelaunchersidecar.ui.common.OneLine
import com.biskyt.tubelaunchersidecar.ui.common.Toggle
import com.biskyt.tubelaunchersidecar.ui.common.rememberFirstFocus
import com.biskyt.tubelaunchersidecar.ui.theme.Palette
import com.biskyt.tubelaunchersidecar.ui.theme.bd
import java.io.IOException
import kotlinx.coroutines.launch

@Composable
fun SignOutPanel(sidecar: Sidecar, state: SavedState, onDismiss: () -> Unit) = BoardPanel(onDismiss) {
    BoardPanelTitle(state.account?.name ?: "YouTube account")
    BoardPanelText(
        "If you sign out, the app forgets your channels and shows no more cards. A backup keeps them. SmartTube does not change."
    )
    BoardOption("Stay signed in", modifier = rememberFirstFocus(), onClick = onDismiss)
    BoardOption("Sign out", danger = true) {
        sidecar.change { s, _ -> Library.signOut(s) }
        onDismiss()
    }
}

/** The account's subscriptions, A to Z: the chosen ones first, as they were when the panel opened. */
@Composable
fun ChannelsPanel(sidecar: Sidecar, state: SavedState, onDismiss: () -> Unit) = BoardPanel(onDismiss, scroll = false) {
    val channels = remember(state.subscriptions) {
        state.subscriptions.sortedWith(compareBy({ it.id !in state.followed }, { it.name.lowercase() }))
    }
    BoardPanelTitle("Channels")
    BoardPanelSubtitle("Continue watching shows part-watched and new videos of these channels only.")
    if (channels.isEmpty()) {
        BoardPanelText("There are no subscriptions yet. If an update runs now, they show here when it ends.")
        BoardOption("Update now", modifier = rememberFirstFocus()) { sidecar.startRefresh(force = true) }
    }
    val first = rememberFirstFocus()
    // The new videos of the channels chosen now come once, as the panel closes.
    val before = remember { state.followed }
    val chosen by rememberUpdatedState(state.followed - before)
    DisposableEffect(Unit) { onDispose { if (chosen.isNotEmpty()) sidecar.startFeeds(chosen) } }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(BoardPanelGap)) {
        items(channels, key = { it.id }) { channel ->
            val on = channel.id in state.followed
            BoardRow(
                { sidecar.change { s, _ -> Library.follow(s, channel.id, channel.id !in s.followed) } },
                if (channel == channels.first()) first else Modifier
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.bd, vertical = 6.bd),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OneLine(channel.name, BoardOptionText.current, Modifier.weight(1f), LocalContentColor.current)
                    Toggle(on)
                }
            }
        }
    }
}

/** For a TV that has no screen to give a permission. [command] gives it from a computer. */
@Composable
fun AccessPanel(command: String, onDismiss: () -> Unit) = BoardPanel(onDismiss) {
    BoardPanelTitle("This TV has no screen for it")
    AdbCommand(command)
    BoardOption("Close", modifier = rememberFirstFocus(), onClick = onDismiss)
}

@Composable
private fun AdbCommand(command: String) {
    BoardPanelText("From a computer, give the access with this command:")
    BoardPanelText(command)
}

/** Chooses a backup, says what is in it, and restores it. [file] is one that another app opened. */
@Composable
fun RestorePanel(sidecar: Sidecar, file: Uri?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var latest by remember { mutableStateOf<Backup?>(null) }
    var chosen by remember { mutableStateOf<Backup?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    suspend fun read(uri: Uri) = try {
        problem = null
        chosen = sidecar.readBackup(uri)
    } catch (e: IOException) {
        problem = e.message
    }
    LaunchedEffect(file) {
        latest = sidecar.latestBackup()
        file?.let { read(it) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let { scope.launch { read(it) } }
    }
    BoardPanel(onDismiss) {
        BoardPanelTitle("Restore a backup")
        val backup = chosen
        if (backup != null) {
            BoardPanelText(
                "${ago(backup.madeAt)}: ${backup.account.name ?: "YouTube account"}, channels: ${backup.followed.size}."
            )
            BoardPanelText("The app's settings, account and channels change to those of the backup.")
            BoardOption("Restore", modifier = rememberFirstFocus("restore")) {
                sidecar.restore(backup)
                onDismiss()
            }
            BoardOption("Cancel", onClick = onDismiss)
        } else {
            BoardPanelText("Copies are in the TV's ${BackupFiles.FOLDER} folder.")
            problem?.let { BoardPanelText(it, color = Palette.danger) }
            BoardOption("Choose a file", modifier = rememberFirstFocus()) {
                if (!pickBackup(context, picker::launch)) {
                    problem = "This TV has no file picker. Open the backup from a file manager, with Tube Launcher Sidecar."
                }
            }
            latest?.let { BoardOption("Latest backup", ago(it.madeAt)) { chosen = it } }
        }
    }
}

internal fun ago(time: Long) = DateUtils.getRelativeTimeSpanString(time).toString()

/** What YouTube and SmartTube give to the TV's home screen: see [TvRows]. */
@Composable
fun TvRowsPanel(app: SmartTubeApp, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val rows = remember { TvRows(context.applicationContext) }
    var allowed by remember { mutableStateOf(rows.allowed) }
    var looks by remember { mutableIntStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = rows.allowed }
    val parts by produceState<List<TvRows.Part>?>(null, allowed, looks) {
        value = null
        if (allowed) value = rows.read()
    }
    BoardPanel(onDismiss, width = 640.bd, scroll = false) {
        BoardPanelTitle("What the TV's rows hold")
        if (!allowed) {
            BoardPanelText("The app needs the TV listings permission to read them. If Android does not ask, use a computer.")
            AdbCommand("adb shell pm grant ${context.packageName} ${TvRows.PERMISSION}")
            BoardOption("Allow", modifier = rememberFirstFocus("allow")) { ask.launch(TvRows.PERMISSION) }
            return@BoardPanel
        }
        BoardOption("Read again", modifier = rememberFirstFocus()) { looks++ }
        BoardOption("Ask ${app.label} to update its rows", "Then wait a minute, and read again.") {
            context.say(if (rows.askSmartTube(app)) "Asked ${app.label}" else "${app.label} is not installed")
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(BoardPanelGap)) {
            parts.orEmpty().forEach { part ->
                item { BoardPanelSubtitle(part.title) }
                // A row for each, so that the remote can scroll to it.
                items(part.lines) { line -> BoardRow({}) { Text(line, Modifier.padding(10.bd), style = BoardHelpText.current) } }
            }
        }
    }
}
