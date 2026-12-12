package com.fatih.fatixpaint.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val FxPurple = Color(0xFF8B5CF6)
val FxBlue = Color(0xFF3B82F6)
val FxCyan = Color(0xFF22D3EE)

private val DarkColors = darkColorScheme(
    primary = FxPurple, secondary = FxBlue, tertiary = FxCyan,
    background = Color(0xFF0B0716), surface = Color(0xFF140E26), surfaceVariant = Color(0xFF221A3D),
    onBackground = Color(0xFFEDE9FE), onSurface = Color(0xFFEDE9FE), onSurfaceVariant = Color(0xFFC4B5FD)
)
private val LightColors = lightColorScheme(
    primary = Color(0xFF6D3BE0), secondary = Color(0xFF2563EB), tertiary = Color(0xFF0891B2)
)

@Composable
fun FatiXTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
}
