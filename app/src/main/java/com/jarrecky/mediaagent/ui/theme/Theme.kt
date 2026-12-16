package com.jarrecky.mediaagent.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarrecky.mediaagent.R

/*
 * "Contact sheet" theme: the app is a photo editor's desk. Paper-grey background, prints on a
 * slightly brighter surface, archival blue-black ink for text, and two grease pencils — red for
 * "remove", yellow for "keep" — which are the only loud colours anywhere (see GreasePencil.kt).
 * Dynamic colour is deliberately off: the pencils only read as pencils against this paper.
 */

private object Palette {
    val Paper = Color(0xFFECEEED)
    val Print = Color(0xFFFAFBFA)
    val PrintDim = Color(0xFFE2E5E4)
    val Ink = Color(0xFF1E3348)
    val InkSoft = Color(0xFF465A6C)
    val Silver = Color(0xFF8A949B)
    val SilverLight = Color(0xFFC9CED1)
    val RedPencil = Color(0xFFC53A2C)
    val YellowPencil = Color(0xFFE9B526)

    // Dark: a slate negative rather than pure black.
    val Slate = Color(0xFF1B2329)
    val SlateRaised = Color(0xFF232D34)
    val SlateHigh = Color(0xFF2C3840)
    val InkOnSlate = Color(0xFFDDE4EA)
    val BlueOnSlate = Color(0xFFA9C3DC)
    val RedOnSlate = Color(0xFFE8604E)
    val YellowOnSlate = Color(0xFFF2C94C)
}

private val LightScheme = lightColorScheme(
    primary = Palette.Ink,
    onPrimary = Palette.Print,
    primaryContainer = Color(0xFFD3DEE9),
    onPrimaryContainer = Palette.Ink,
    secondary = Palette.InkSoft,
    onSecondary = Palette.Print,
    secondaryContainer = Color(0xFFDDE3E6),
    onSecondaryContainer = Palette.Ink,
    tertiary = Color(0xFF7A5A00),
    onTertiary = Palette.Print,
    tertiaryContainer = Color(0xFFF7E3A6),
    onTertiaryContainer = Color(0xFF3D2C00),
    error = Palette.RedPencil,
    onError = Palette.Print,
    errorContainer = Color(0xFFF6D9D4),
    onErrorContainer = Color(0xFF5E140C),
    background = Palette.Paper,
    onBackground = Palette.Ink,
    surface = Palette.Paper,
    onSurface = Palette.Ink,
    surfaceVariant = Palette.PrintDim,
    onSurfaceVariant = Palette.InkSoft,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Palette.Print,
    surfaceContainer = Palette.Print,
    surfaceContainerHigh = Color(0xFFF2F4F3),
    surfaceContainerHighest = Palette.PrintDim,
    outline = Palette.Silver,
    outlineVariant = Palette.SilverLight,
    inverseSurface = Palette.Ink,
    inverseOnSurface = Palette.Print,
    inversePrimary = Palette.BlueOnSlate,
)

private val DarkScheme = darkColorScheme(
    primary = Palette.BlueOnSlate,
    onPrimary = Color(0xFF0F2233),
    primaryContainer = Color(0xFF2F4A63),
    onPrimaryContainer = Palette.InkOnSlate,
    secondary = Color(0xFFB4C2CD),
    onSecondary = Palette.Slate,
    secondaryContainer = Palette.SlateHigh,
    onSecondaryContainer = Palette.InkOnSlate,
    tertiary = Palette.YellowOnSlate,
    onTertiary = Color(0xFF3D2C00),
    tertiaryContainer = Color(0xFF5A4300),
    onTertiaryContainer = Color(0xFFF7E3A6),
    error = Palette.RedOnSlate,
    onError = Color(0xFF4A0E07),
    errorContainer = Color(0xFF6E2017),
    onErrorContainer = Color(0xFFF6D9D4),
    background = Palette.Slate,
    onBackground = Palette.InkOnSlate,
    surface = Palette.Slate,
    onSurface = Palette.InkOnSlate,
    surfaceVariant = Palette.SlateHigh,
    onSurfaceVariant = Color(0xFFAEB9C1),
    surfaceContainerLowest = Color(0xFF151C21),
    surfaceContainerLow = Palette.SlateRaised,
    surfaceContainer = Palette.SlateRaised,
    surfaceContainerHigh = Palette.SlateHigh,
    surfaceContainerHighest = Color(0xFF35424B),
    outline = Color(0xFF6F7B83),
    outlineVariant = Color(0xFF3A464E),
    inverseSurface = Palette.InkOnSlate,
    inverseOnSurface = Palette.Slate,
    inversePrimary = Palette.Ink,
)

/** The two grease pencils. Not part of Material's scheme, so they get their own local. */
@Immutable
data class PencilColors(val remove: Color, val keep: Color)

val LocalPencils = staticCompositionLocalOf { PencilColors(Palette.RedPencil, Palette.YellowPencil) }

private val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
)

/** Condensed cut for place names, headings and numbers: tall and tight, like a caption on a print box. */
val BarlowCondensed = FontFamily(
    Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_condensed_bold, FontWeight.Bold),
)

private fun condensed(size: Int, line: Int, weight: FontWeight = FontWeight.SemiBold, tracking: Double = 0.0) =
    TextStyle(fontFamily = BarlowCondensed, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.sp)

private fun body(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Double = 0.0) =
    TextStyle(fontFamily = Barlow, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.sp)

// A modular scale (roughly 1.2) anchored at 16sp body text.
private val AppTypography = Typography(
    displayLarge = condensed(56, 60, FontWeight.Bold, -0.5),
    displayMedium = condensed(44, 48, FontWeight.Bold, -0.25),
    displaySmall = condensed(36, 40, FontWeight.Bold),
    headlineLarge = condensed(32, 36, FontWeight.Bold),
    headlineMedium = condensed(28, 32, FontWeight.Bold),
    headlineSmall = condensed(24, 28, FontWeight.SemiBold),
    titleLarge = condensed(22, 26, FontWeight.SemiBold),
    titleMedium = body(17, 24, FontWeight.SemiBold),
    titleSmall = body(15, 20, FontWeight.SemiBold),
    bodyLarge = body(16, 24),
    bodyMedium = body(15, 22),
    bodySmall = body(13, 19, tracking = 0.1),
    labelLarge = body(15, 20, FontWeight.Medium, 0.1),
    labelMedium = body(13, 16, FontWeight.Medium, 0.2),
    labelSmall = body(12, 16, FontWeight.Medium, 0.2),
)

// Shape hierarchy: photos are nearly square-cornered prints, containers are softer, sheets softest.
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Corner radius for photo thumbnails: a print, not a card. */
val PrintShape = RoundedCornerShape(3.dp)

@Composable
fun MediaAgentTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val dark = darkTheme
    val pencils = if (dark) PencilColors(Palette.RedOnSlate, Palette.YellowOnSlate) else PencilColors(Palette.RedPencil, Palette.YellowPencil)
    androidx.compose.runtime.CompositionLocalProvider(LocalPencils provides pencils) {
        MaterialTheme(
            colorScheme = if (dark) DarkScheme else LightScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
