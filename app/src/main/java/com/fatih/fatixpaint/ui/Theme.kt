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

val FxPurple = Color(0xFF16B8A6) // legacy name retained; now the primary accent is teal
val FxBlue = Color(0xFF3B82F6)
val FxCyan = Color(0xFF38BDF8)
val FxPink = Color(0xFFF59E0B)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF16B8A6),
    onPrimary = Color(0xFF062A28),
    primaryContainer = Color(0xFF164E4A),
    onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = Color(0xFF60A5FA),
    onSecondary = Color(0xFF071A32),
    tertiary = Color(0xFFF59E0B),
    background = Color(0xFF101820),
    surface = Color(0xFF17232D),
    surfaceVariant = Color(0xFF263442),
    onBackground = Color(0xFFE8EEF3),
    onSurface = Color(0xFFE8EEF3),
    onSurfaceVariant = Color(0xFFB8C5D0),
    outline = Color(0xFF526272)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0F9488), secondary = Color(0xFF2563EB), tertiary = Color(0xFFD97706),
    background = Color(0xFFF1F5F9), surface = Color(0xFFFFFFFF), surfaceVariant = Color(0xFFE2E8F0)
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
