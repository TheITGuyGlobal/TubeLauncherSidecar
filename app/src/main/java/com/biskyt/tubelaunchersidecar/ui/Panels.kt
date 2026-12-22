package com.biskyt.tubelaunchersidecar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.biskyt.tubelaunchersidecar.PlaybackListener
import com.biskyt.tubelaunchersidecar.Sidecar
import com.biskyt.tubelaunchersidecar.core.Library
import com.biskyt.tubelaunchersidecar.core.SavedState
import com.biskyt.tubelaunchersidecar.core.SignInCode
import com.biskyt.tubelaunchersidecar.core.SignInResult
import com.biskyt.tubelaunchersidecar.core.YouTubeAccount
import com.biskyt.tubelaunchersidecar.ui.common.BoardOption
import com.biskyt.tubelaunchersidecar.ui.common.BoardOptionText
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanel
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanelGap
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanelSubtitle
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanelText
import com.biskyt.tubelaunchersidecar.ui.common.BoardPanelTitle
import com.biskyt.tubelaunchersidecar.ui.common.BoardRow
import com.biskyt.tubelaunchersidecar.ui.common.OneLine
import com.biskyt.tubelaunchersidecar.ui.common.QrCode
import com.biskyt.tubelaunchersidecar.ui.common.Toggle
import com.biskyt.tubelaunchersidecar.ui.common.rememberFirstFocus
import com.biskyt.tubelaunchersidecar.ui.theme.bd
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed interface SignInStep {
    data object Starting : SignInStep
    data class Code(val code: SignInCode) : SignInStep
    data class Choose(val code: SignInCode, val refreshToken: String, val accounts: List<YouTubeAccount>) : SignInStep
    data class Failed(val reason: String) : SignInStep
}

/** Signs in to YouTube with a code that the user types on a phone or computer. */
@Composable
fun SignInPanel(sidecar: Sidecar, onDismiss: () -> Unit) {
    var step by remember { mutableStateOf<SignInStep>(SignInStep.Starting) }
    var tries by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(tries) {
        step = SignInStep.Starting
        step = try {
            val code = sidecar.youTube.startSignIn()
            step = SignInStep.Code(code)
            when (val result = waitForUser(sidecar, code)) {
                is SignInResult.Done -> {
                    val accounts = sidecar.youTube.accounts(result.refreshToken, code.client)
                    if (accounts.size < 2) {
                        sidecar.signIn(result.refreshToken, code.client, accounts.firstOrNull())
                        onDismiss()
                        return@LaunchedEffect
                    }
                    SignInStep.Choose(code, result.refreshToken, accounts)
                }
                is SignInResult.Failed -> SignInStep.Failed(result.reason)
            }
        } catch (e: IOException) {
            SignInStep.Failed(e.message ?: "No connection to YouTube")
        }
    }
    BoardPanel(onDismiss) {
        BoardPanelTitle("Sign in to YouTube")
        when (val s = step) {
            SignInStep.Starting -> BoardPanelText("Asking YouTube for a code…")
            is SignInStep.Code -> CodeStep(s.code, onDismiss)
            is SignInStep.Choose -> {
                BoardPanelSubtitle("Choose the account that you use in SmartTube.")
                val first = rememberFirstFocus()
                val start = s.accounts.indexOfFirst { it.selected }.coerceAtLeast(0)
                s.accounts.forEachIndexed { i, account ->
                    BoardOption(account.name, modifier = if (i == start) first else Modifier) {
                        scope.launch {
                            sidecar.signIn(s.refreshToken, s.code.client, account)
                            onDismiss()
                        }
                    }
                }
            }
            is SignInStep.Failed -> {
                BoardPanelText(s.reason)
                BoardOption("Try again", modifier = rememberFirstFocus()) { tries++ }
            }
        }
    }
}

@Composable
private fun CodeStep(code: SignInCode, onDismiss: () -> Unit) {
    BoardPanelText("On a phone or computer, open ${code.url.removePrefix("https://www.")} and type this code:")
    Text(code.userCode, style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(vertical = 8.bd))
    QrCode(code.url, Modifier.size(150.bd))
    BoardPanelText("Google shows this as a sign-in to YouTube on TV. This panel closes when you finish.", Modifier.padding(vertical = 8.bd))
    BoardOption("Cancel", modifier = rememberFirstFocus(), onClick = onDismiss)
}

/** Asks YouTube, as often as it allows, until the user finished or the code is too old. */
private suspend fun waitForUser(sidecar: Sidecar, code: SignInCode): SignInResult.End {
    var wait = code.intervalMs
    var left = code.expiresInMs
    while (left > 0) {
        delay(wait)
        left -= wait
        val result = try {
            sidecar.youTube.checkSignIn(code)
        } catch (_: IOException) {
            SignInResult.Waiting // The connection can come back while the code is good.
        }
        when (result) {
            SignInResult.Waiting -> Unit
            SignInResult.SlowDown -> wait += code.intervalMs
            is SignInResult.End -> return result
        }
    }
    return SignInResult.Failed("The code is too old.")
}

@Composable
fun SignOutPanel(sidecar: Sidecar, state: SavedState, onDismiss: () -> Unit) = BoardPanel(onDismiss) {
    BoardPanelTitle(state.account?.name ?: "YouTube account")
    BoardPanelText("If you sign out, the app forgets your subscriptions and the channels that you chose. SmartTube does not change.")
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
    BoardPanelTitle("Channels for new videos")
    BoardPanelSubtitle("OK turns a channel on or off.")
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

/** For a TV with no notification access page. */
@Composable
fun AccessPanel(onDismiss: () -> Unit) = BoardPanel(onDismiss) {
    BoardPanelTitle("Notification access")
    BoardPanelText("This TV has no screen for it. From a computer, give the access with this command:")
    BoardPanelText("adb shell cmd notification allow_listener com.biskyt.tubelaunchersidecar/${PlaybackListener::class.java.name}")
    BoardOption("Close", modifier = rememberFirstFocus(), onClick = onDismiss)
}
