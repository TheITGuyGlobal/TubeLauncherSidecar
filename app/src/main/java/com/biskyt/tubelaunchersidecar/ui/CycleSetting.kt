package com.biskyt.tubelaunchersidecar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.biskyt.tubelaunchersidecar.ui.common.SettingRow
import com.biskyt.tubelaunchersidecar.ui.common.cardColor
import com.biskyt.tubelaunchersidecar.ui.theme.Palette

/**
 * A setting shown as "◀ [value] ▶", as in MyTVLauncher. Left and Right step it back and forward: [onStep] gets -1 or 1.
 * If the user holds the key, the steps go on. [onClick] is for OK or a tap.
 */
@Composable
fun CycleSettingRow(
    label: String,
    help: String?,
    value: String,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = { onStep(1) }
) {
    val keys = Modifier.onPreviewKeyEvent { e ->
        val step = when (e.key) {
            Key.DirectionLeft -> -1
            Key.DirectionRight -> 1
            else -> return@onPreviewKeyEvent false
        }
        if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount % REPEATS_IN_A_STEP == 0) onStep(step)
        true
    }
    SettingRow(label, help, onClick, modifier.then(keys)) {
        Text(
            "◀ $value ▶",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                .background(cardColor(Palette.surfaceHigh, CHIP_ON_ACCENT))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

/**
 * A number in [range], in steps of 1. Left and Right stop at its ends. OK goes from the last number to the first, as a
 * tap can only go forward. [change] gets the change to make, because a held key can be faster than the saved value.
 */
@Composable
fun NumberSettingRow(label: String, help: String?, value: String, range: IntRange, change: ((Int) -> Int) -> Unit) = CycleSettingRow(
    label,
    help,
    value,
    { step -> change { (it + step).coerceIn(range) } },
    onClick = { change { if (it >= range.last) range.first else it + 1 } }
)

/** A held key repeats about 20 times a second: too fast to stop at a number. */
private const val REPEATS_IN_A_STEP = 3

/** On a card's accent fill: a value chip faint. */
private const val CHIP_ON_ACCENT = 0.14f
