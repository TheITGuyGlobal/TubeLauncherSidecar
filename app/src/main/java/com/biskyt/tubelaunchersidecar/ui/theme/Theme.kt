package com.biskyt.tubelaunchersidecar.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import com.biskyt.tubelaunchersidecar.R
import com.biskyt.tubelaunchersidecar.core.ui.AccentPalette
import com.biskyt.tubelaunchersidecar.ui.common.LocalTouch
import com.biskyt.tubelaunchersidecar.ui.common.hasTouchScreen

/** Neutral greys so any accent colour works. */
object Palette {
    val background = Color(0xFF0F1114)
    val surface = Color(0xFF181B20)
    val surfaceHigh = Color(0xFF22262D)
    val surfaceLow = Color(0xFF14171B)
    val track = Color(0xFF2A2F37)
    val text = Color(0xFFF1F3F6)
    val textMuted = Color(0xFFE2E6EB)
    val textDim = Color(0xFFBCC2CB)
    val live = Color(0xFFE25555)

    // Orange, as MyPlexPlayer's: well away from the accent presets, so a warning does not look like focus.
    val warning = Color(0xFFFF8A4C)
    val danger = Color(0xFFE58080)
}

/**
 * Settings › large text in MyPlexPlayer. The launcher has no such setting (the owner, 2026-11-14), so it is always
 * false: kept so that Board.kt stays as MyPlexPlayer has it.
 */
val LocalLargeText = staticCompositionLocalOf { false }

@Immutable
data class Accent(val color: Color, val tint: Color, val soft: Color, val onAccent: Color)

val LocalAccent = staticCompositionLocalOf { Accent(Color(AccentPalette.DEFAULT), Color.Transparent, Color.White, Color.Black) }

@OptIn(ExperimentalTextApi::class)
private fun nunito(weight: Int) =
    Font(R.font.nunito, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

internal const val BOLD = 700
internal const val MEDIUM = 500
internal const val SEMI_BOLD = 600
internal const val EXTRA_BOLD = 800

val Nunito = FontFamily(nunito(MEDIUM), nunito(SEMI_BOLD), nunito(BOLD), nunito(EXTRA_BOLD))

/** Text is drawn this much smaller than its nominal size (a lighter look than the first designs). */
internal const val TEXT_SCALE = 0.92f

private fun style(size: Int, weight: Int) =
    TextStyle(fontFamily = Nunito, fontSize = (size * TEXT_SCALE).sp, fontWeight = FontWeight(weight), color = Palette.text)

/**
 * Text sizes for the 10-foot UI, as MyPlexPlayer's (the launcher has no large text setting). Two weights: bold (700)
 * for headings, titles and labels, medium (500) for other text.
 */
private fun typography(): Typography {
    return Typography(
        displaySmall = style(36, BOLD),
        headlineLarge = style(30, BOLD),
        headlineMedium = style(26, BOLD),
        headlineSmall = style(22, BOLD),
        titleLarge = style(20, BOLD),
        titleMedium = style(18, BOLD),
        titleSmall = style(16, BOLD),
        bodyLarge = style(17, MEDIUM),
        bodyMedium = style(15, MEDIUM),
        bodySmall = style(13, MEDIUM),
        labelLarge = style(16, BOLD),
        labelMedium = style(14, BOLD),
        labelSmall = style(12, BOLD)
    )
}

private const val DESIGN_WIDTH = 1280f

@Composable
fun LauncherTheme(accentArgb: Int = AccentPalette.DEFAULT, content: @Composable () -> Unit) {
    // Derived once per accent change; nothing is recomputed while drawing.
    val accent = remember(accentArgb) {
        AccentPalette.from(accentArgb).let { Accent(Color(it.accent), Color(it.tint), Color(it.soft), Color(it.onAccent)) }
    }
    val colors = remember(accent) {
        darkColorScheme(
            primary = accent.color,
            onPrimary = accent.onAccent,
            background = Palette.background,
            onBackground = Palette.text,
            surface = Palette.surface,
            onSurface = Palette.text,
            surfaceVariant = Palette.surfaceHigh,
            onSurfaceVariant = Palette.textMuted,
            border = accent.color
        )
    }
    val type = remember { typography() }
    val onAccentType = remember(type, accent.onAccent) { type.inColor(accent.onAccent) }
    // Layouts are designed on a 1280-unit-wide canvas (like the mockups). TVs report ~960 dp (1080p at xhdpi, 720p at
    // tvdpi), so scale density to make 1280 units span the screen: identical look on every TV, no per-size layouts.
    val density = LocalDensity.current
    val widthPx = LocalWindowInfo.current.containerSize.width
    val scaled = remember(density, widthPx) {
        if (widthPx > 0) Density(widthPx / DESIGN_WIDTH, density.fontScale) else density
    }
    val context = LocalContext.current
    val touch = remember { context.hasTouchScreen() }
    CompositionLocalProvider(
        LocalAccent provides accent,
        LocalDensity provides scaled,
        LocalTouch provides touch,
        LocalOnAccentTypography provides onAccentType
    ) {
        MaterialTheme(colorScheme = colors, typography = type, content = content)
    }
}

/** The theme's text styles in the accent's text colour, for text on the accent fill (see FilledCardText): made once. */
val LocalOnAccentTypography = staticCompositionLocalOf { Typography() }

/** These styles in [color]. */
private fun Typography.inColor(color: Color) = copy(
    displayLarge = displayLarge.copy(color = color),
    displayMedium = displayMedium.copy(color = color),
    displaySmall = displaySmall.copy(color = color),
    headlineLarge = headlineLarge.copy(color = color),
    headlineMedium = headlineMedium.copy(color = color),
    headlineSmall = headlineSmall.copy(color = color),
    titleLarge = titleLarge.copy(color = color),
    titleMedium = titleMedium.copy(color = color),
    titleSmall = titleSmall.copy(color = color),
    bodyLarge = bodyLarge.copy(color = color),
    bodyMedium = bodyMedium.copy(color = color),
    bodySmall = bodySmall.copy(color = color),
    labelLarge = labelLarge.copy(color = color),
    labelMedium = labelMedium.copy(color = color),
    labelSmall = labelSmall.copy(color = color)
)
