package com.biskyt.tubelaunchersidecar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.biskyt.tubelaunchersidecar.Sidecar
import com.biskyt.tubelaunchersidecar.core.SignInCode
import com.biskyt.tubelaunchersidecar.core.SignInResult
import com.biskyt.tubelaunchersidecar.core.YouTubeAccount
import com.biskyt.tubelaunchersidecar.ui.common.PillButton
import com.biskyt.tubelaunchersidecar.ui.common.QrCode
import com.biskyt.tubelaunchersidecar.ui.common.rememberFirstFocus
import com.biskyt.tubelaunchersidecar.ui.theme.Palette
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal sealed interface SignInStep {
    data object Starting : SignInStep
    data class Code(val code: SignInCode) : SignInStep
    data class Choose(val code: SignInCode, val refreshToken: String, val accounts: List<YouTubeAccount>) : SignInStep
    data class Failed(val reason: String) : SignInStep
}

/** The whole app until the user signs in: it has nothing to show without YouTube. [problem] says why a sign-in ended. */
@Composable
fun SignInScreen(sidecar: Sidecar, problem: String?, restore: () -> Unit, check: () -> Unit) {
    var step by remember { mutableStateOf<SignInStep>(SignInStep.Starting) }
    var tries by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(tries) {
        lifecycle.shown()
        step = SignInStep.Starting
        step = try {
            val code = sidecar.youTube.startSignIn()
            step = SignInStep.Code(code)
            when (val result = waitForUser(sidecar, code, lifecycle)) {
                is SignInResult.Failed -> SignInStep.Failed(result.reason)
                is SignInResult.Done -> {
                    val accounts = sidecar.youTube.accounts(result.refreshToken, code.client)
                    if (accounts.size < 2) {
                        // This screen goes as the account comes.
                        sidecar.signIn(result.refreshToken, code.client, accounts.firstOrNull())
                        return@LaunchedEffect
                    }
                    SignInStep.Choose(code, result.refreshToken, accounts)
                }
            }
        } catch (e: IOException) {
            SignInStep.Failed(e.message ?: "No connection to YouTube")
        }
    }
    SignInPage(step, problem, { tries++ }, restore, check) { account ->
        (step as? SignInStep.Choose)?.let { sidecar.signIn(it.refreshToken, it.code.client, account) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SignInPage(
    step: SignInStep,
    problem: String?,
    retry: () -> Unit,
    restore: () -> Unit,
    check: () -> Unit,
    choose: (YouTubeAccount) -> Unit
) {
    Row(
        Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(40.dp),
        horizontalArrangement = Arrangement.spacedBy(56.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Sign in to YouTube", style = MaterialTheme.typography.headlineLarge)
            problem?.let { Text(it, color = Palette.danger) }
            when (step) {
                is SignInStep.Choose -> Accounts(step.accounts, choose)
                is SignInStep.Failed -> Text(step.reason)
                else -> Text(
                    "Scan the code with your phone, and allow the sign-in. Google shows it as YouTube on TV. The app then shows your " +
                        "part-watched videos, and new videos from the channels that you choose, in Continue watching."
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (step !is SignInStep.Choose) PillButton("Get a new code", retry, rememberFirstFocus())
                PillButton("Restore a backup", restore)
                PillButton("Check the TV's rows", check)
            }
        }
        (step as? SignInStep.Code)?.let { Code(it.code) }
    }
}

@Composable
private fun Code(code: SignInCode) =
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        QrCode(code.qrUrl, Modifier.size(230.dp))
        Text("Or open ${code.url.removePrefix("https://www.")} and type")
        Text(code.userCode, style = MaterialTheme.typography.displaySmall)
    }

@Composable
private fun Accounts(accounts: List<YouTubeAccount>, choose: (YouTubeAccount) -> Unit) {
    val first = rememberFirstFocus()
    val start = accounts.indexOfFirst { it.selected }.coerceAtLeast(0)
    Text("Choose the account that you use in SmartTube.")
    accounts.forEachIndexed { i, account ->
        PillButton(account.name, { choose(account) }, if (i == start) first else Modifier)
    }
}

/** Waits while the app is not on the screen. */
private suspend fun Lifecycle.shown() = currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }

/** Asks YouTube, as often as it allows, until the user finished or the code is too old. */
private suspend fun waitForUser(sidecar: Sidecar, code: SignInCode, lifecycle: Lifecycle): SignInResult.End {
    var wait = code.intervalMs
    var left = code.expiresInMs
    while (left > 0) {
        delay(wait)
        lifecycle.shown()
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
