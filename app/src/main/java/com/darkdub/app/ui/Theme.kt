package com.darkdub.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.darkdub.app.R

object DP {
    val Bg = Color(0xFF070709)
    val BgSoft = Color(0xFF100E13)
    val Card = Color(0xFF141218)
    val CardHigh = Color(0xFF1C1922)
    val Field = Color(0xFF0E0D12)
    val Border = Color(0xFF332B1A)
    val BorderSoft = Color(0xFF231E14)
    val Text = Color(0xFFF8F4EA)
    val TextSecondary = Color(0xFFC8BFA9)
    val TextMuted = Color(0xFF918873)
    val BrandStart = Color(0xFFF5C84B)
    val BrandEnd = Color(0xFFC48216)
    val Brand = Color(0xFFE6B335)
    val Warning = Color(0xFFFFB84D)
    val Accent = Color(0xFFFFE07D)
    val Danger = Color(0xFFE85454)
    val DangerSoft = Color(0xFFFFD8D8)
    val OnBrand = Color(0xFF140E02)

    val BrandGradient = Brush.horizontalGradient(listOf(BrandStart, Brand, BrandEnd))
    val BrandGradientDiagonal = Brush.linearGradient(listOf(Accent, Brand, BrandEnd))
    val DangerGradient = Brush.horizontalGradient(listOf(Color(0xFFFF7A5F), Danger))
    val ScreenGradient = Brush.verticalGradient(listOf(BgSoft, Bg, Bg))
}

private val Vazirmatn = FontFamily(Font(R.font.vazirmatn))

private fun vazirmatnTextStyle(
    fontSize: Int,
    lineHeight: Int? = null,
    fontWeight: FontWeight = FontWeight.Normal,
    letterSpacing: Float = 0f
) = TextStyle(
    fontFamily = Vazirmatn,
    fontSize = fontSize.sp,
    lineHeight = (lineHeight ?: fontSize).sp,
    fontWeight = fontWeight,
    letterSpacing = letterSpacing.sp
)

private val DPTypography = Typography(
    displayLarge = vazirmatnTextStyle(57, 64),
    displayMedium = vazirmatnTextStyle(45, 52),
    displaySmall = vazirmatnTextStyle(36, 44),
    headlineLarge = vazirmatnTextStyle(32, 40),
    headlineMedium = vazirmatnTextStyle(28, 36),
    headlineSmall = vazirmatnTextStyle(24, 32),
    titleLarge = vazirmatnTextStyle(22, 28),
    titleMedium = vazirmatnTextStyle(16, 24, FontWeight.Medium),
    titleSmall = vazirmatnTextStyle(14, 20, FontWeight.Medium),
    bodyLarge = vazirmatnTextStyle(16, 24),
    bodyMedium = vazirmatnTextStyle(14, 20),
    bodySmall = vazirmatnTextStyle(12, 16),
    labelLarge = vazirmatnTextStyle(14, 20, FontWeight.Medium),
    labelMedium = vazirmatnTextStyle(12, 16, FontWeight.Medium),
    labelSmall = vazirmatnTextStyle(11, 16, FontWeight.Medium)
)

private val DarkScheme = darkColorScheme(
    primary = DP.Brand,
    onPrimary = DP.OnBrand,
    secondary = DP.Accent,
    onSecondary = Color(0xFF3A2B0D),
    tertiary = DP.BrandStart,
    onTertiary = DP.OnBrand,
    background = DP.Bg,
    onBackground = DP.Text,
    surface = DP.Card,
    onSurface = DP.Text,
    surfaceVariant = DP.CardHigh,
    onSurfaceVariant = DP.TextSecondary,
    outline = DP.Border,
    outlineVariant = DP.BorderSoft,
    scrim = Color(0xCC000000),
    error = DP.Danger,
    onError = DP.Text,
    errorContainer = Color(0xFF4A1520),
    onErrorContainer = DP.DangerSoft,
    surfaceContainerLowest = DP.Bg,
    surfaceContainerLow = DP.Card,
    surfaceContainer = DP.CardHigh,
    surfaceContainerHigh = Color(0xFF221E29),
    surfaceContainerHighest = Color(0xFF2A2532)
)

@Composable
fun DarkdubTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        typography = DPTypography,
        content = content
    )
}
