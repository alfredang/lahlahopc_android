package com.tertiaryinfotech.plannerapp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// LahLah family tokens, matching the iPhone app's asset catalog (AccentColor / Background / Card).
// Ember text on a light background uses the darker EmberInk so it stays readable.
val EmberInk = Color(0xFFAE4914)
val Ember = Color(0xFFE8743B)
val BgLight = Color(0xFFF1F1F3)
val BgDark = Color(0xFF141417)
val CardLight = Color(0xFFFFFFFF)
val CardDark = Color(0xFF1F1F23)
private val Ink = Color(0xFF0E0E11)
private val InkDark = Color(0xFFF7F7F9)

private val LightColors = lightColorScheme(
    primary = EmberInk,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFBE3D8),
    onPrimaryContainer = Color(0xFF5A2408),
    secondary = Color(0xFF45454D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFBE3D8),
    onSecondaryContainer = Color(0xFF5A2408),
    tertiary = Color(0xFF45454D),
    background = BgLight,
    onBackground = Ink,
    surface = CardLight,
    onSurface = Ink,
    surfaceTint = EmberInk,
    surfaceVariant = Color(0xFFE8E8EC),
    onSurfaceVariant = Color(0xFF45454D),
    outline = Color(0xFF7A7A84),
    outlineVariant = Color(0xFFD2D2DA),
    surfaceContainerLowest = CardLight,
    surfaceContainerLow = Color(0xFFFAFAFB),
    surfaceContainer = Color(0xFFF7F7F9),
    surfaceContainerHigh = CardLight,
    surfaceContainerHighest = CardLight,
)

private val DarkColors = darkColorScheme(
    primary = Ember,
    onPrimary = BgDark,
    primaryContainer = Color(0xFF4A2A1B),
    onPrimaryContainer = Color(0xFFFFDCCB),
    secondary = Color(0xFFC9C9D1),
    onSecondary = BgDark,
    secondaryContainer = Color(0xFF4A2A1B),
    onSecondaryContainer = Color(0xFFFFDCCB),
    tertiary = Color(0xFFC9C9D1),
    background = BgDark,
    onBackground = InkDark,
    surface = CardDark,
    onSurface = InkDark,
    surfaceTint = Ember,
    surfaceVariant = Color(0xFF2C2C33),
    onSurfaceVariant = Color(0xFFC9C9D1),
    outline = Color(0xFF8E8E99),
    outlineVariant = Color(0xFF45454E),
    surfaceContainerLowest = BgDark,
    surfaceContainerLow = Color(0xFF1B1B20),
    surfaceContainer = Color(0xFF1B1B20),
    surfaceContainerHigh = Color(0xFF29292E),
    surfaceContainerHighest = Color(0xFF29292E),
)

@Composable
fun PlannerAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
