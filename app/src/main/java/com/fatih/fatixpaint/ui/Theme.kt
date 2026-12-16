package com.fatih.fatixpaint.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// "Komik Pop": yellow paper, white cards, thick black ink, pink/cyan accents
val FxInk = Color(0xFF141414)
val FxYellow = Color(0xFFFFD83D)
val FxHotPink = Color(0xFFFF4D8D)
val FxSky = Color(0xFF27C4F5)
val FxPurple = Color(0xFFD6246E) // legacy names retained
val FxBlue = Color(0xFF1D4ED8)
val FxCyan = Color(0xFF0369A1)
val FxPink = Color(0xFFB45309)

private val ComicColors = lightColorScheme(
    primary = Color(0xFFD6246E), onPrimary = Color.White,
    primaryContainer = FxSky, onPrimaryContainer = FxInk,
    secondary = Color(0xFF1D4ED8), onSecondary = Color.White,
    secondaryContainer = FxSky, onSecondaryContainer = FxInk,
    tertiary = Color(0xFFB45309),
    background = FxYellow, onBackground = FxInk,
    surface = Color.White, onSurface = FxInk,
    surfaceVariant = Color(0xFFFFF1B0), onSurfaceVariant = FxInk,
    surfaceTint = Color.White, outline = FxInk
)

/** Comic card: hard offset shadow, fill and thick ink outline. */
fun Modifier.comic(fill: Color, radius: Dp = 14.dp): Modifier = drawBehind {
    val r = CornerRadius(radius.toPx())
    val o = 3.dp.toPx()
    drawRoundRect(FxInk, topLeft = Offset(o, o), size = size, cornerRadius = r)
    drawRoundRect(fill, cornerRadius = r)
    drawRoundRect(FxInk, cornerRadius = r, style = Stroke(2.5.dp.toPx()))
}

private val FxShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

private val FxTypography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.4).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Black),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.1.sp),
        bodyMedium = base.bodyMedium.copy(lineHeight = 21.sp)
    )
}

@Composable
fun FatiXTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ComicColors,
        typography = FxTypography,
        shapes = FxShapes,
        content = content
    )
}
