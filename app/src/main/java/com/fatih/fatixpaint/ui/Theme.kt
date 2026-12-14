package com.fatih.fatixpaint.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Neutral graphite workspace with restrained cyan/violet accents.
val FxPurple = Color(0xFF9B8CFF)
val FxBlue = Color(0xFF4C9DFF)
val FxCyan = Color(0xFF42D6D0)

private val DarkColors = darkColorScheme(
    primary = FxCyan,
    onPrimary = Color(0xFF062321),
    secondary = FxPurple,
    onSecondary = Color(0xFF17122B),
    tertiary = Color(0xFFFFC36B),
    background = Color(0xFF0B1017),
    onBackground = Color(0xFFE8EEF5),
    surface = Color(0xFF151D27),
    onSurface = Color(0xFFE8EEF5),
    surfaceVariant = Color(0xFF202B37),
    onSurfaceVariant = Color(0xFFB7C5D3),
    outline = Color(0xFF526273)
)
private val LightColors = lightColorScheme(
    primary = Color(0xFF087F83), secondary = Color(0xFF6554B8), tertiary = Color(0xFFB56B16)
)

@Composable
fun FatiXTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
}
