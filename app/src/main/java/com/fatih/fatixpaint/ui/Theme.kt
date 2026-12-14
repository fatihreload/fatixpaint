package com.fatih.fatixpaint.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val FxPurple = Color(0xFF9B6BFF)
val FxBlue = Color(0xFF4F8CFF)
val FxCyan = Color(0xFF43D9E8)
val FxPink = Color(0xFFFF6FAE)

private val DarkColors = darkColorScheme(
    primary = FxPurple,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF38245F),
    onPrimaryContainer = Color(0xFFEBDDFF),
    secondary = FxBlue,
    onSecondary = Color.White,
    tertiary = FxCyan,
    background = Color(0xFF0A0912),
    surface = Color(0xFF151322),
    surfaceVariant = Color(0xFF211D32),
    onBackground = Color(0xFFF5F1FF),
    onSurface = Color(0xFFF5F1FF),
    onSurfaceVariant = Color(0xFFC8C0DD),
    outline = Color(0xFF625A78)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF7042D8), secondary = Color(0xFF2868D9), tertiary = Color(0xFF087E91),
    background = Color(0xFFF7F5FC), surface = Color(0xFFFFFFFF), surfaceVariant = Color(0xFFECE7F7)
)

private val FxShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

private val FxTypography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
        bodyMedium = base.bodyMedium.copy(lineHeight = 21.sp)
    )
}

@Composable
fun FatiXTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = FxTypography,
        shapes = FxShapes,
        content = content
    )
}
