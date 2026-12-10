package com.aether.home.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Farbsystem: ruhiger, tiefer Hintergrund, drei Flächen-Ebenen, EIN Akzent (Cyan) plus
 * ein Sekundärton (Violett). Statusfarben sind gedämpft, damit nichts „billig“ grell wirkt.
 */
object AetherColors {
    val Background = Color(0xFF080B11)
    val Surface = Color(0xFF10151F)
    val SurfaceHigh = Color(0xFF171E2B)
    val SurfaceHighest = Color(0xFF1F2838)
    val Outline = Color(0xFF263042)
    val Accent = Color(0xFF5CD6E0)
    val AccentDim = Color(0xFF1C4A52)
    val Accent2 = Color(0xFF9C8CFF)
    val Text = Color(0xFFE8EDF4)
    val TextDim = Color(0xFF93A0B2)
    val TextFaint = Color(0xFF5F6B7D)
    val Danger = Color(0xFFF07178)
    val Ok = Color(0xFF6BD69E)
    val Warn = Color(0xFFF2C46D)
}

/** Einheitliche Abstände – überall dieselben Stufen statt „irgendwelcher“ dp-Werte. */
object Spacing {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

private val AetherScheme = darkColorScheme(
    primary = AetherColors.Accent,
    onPrimary = Color(0xFF00262B),
    primaryContainer = AetherColors.AccentDim,
    onPrimaryContainer = Color(0xFFC9F6FA),
    secondary = AetherColors.Accent2,
    onSecondary = Color(0xFF1A1240),
    secondaryContainer = Color(0xFF2E2763),
    onSecondaryContainer = Color(0xFFE3DEFF),
    background = AetherColors.Background,
    onBackground = AetherColors.Text,
    surface = AetherColors.Surface,
    onSurface = AetherColors.Text,
    surfaceVariant = AetherColors.SurfaceHigh,
    onSurfaceVariant = AetherColors.TextDim,
    surfaceContainerLowest = AetherColors.Background,
    surfaceContainerLow = AetherColors.Surface,
    surfaceContainer = AetherColors.SurfaceHigh,
    surfaceContainerHigh = AetherColors.SurfaceHigh,
    surfaceContainerHighest = AetherColors.SurfaceHighest,
    outline = AetherColors.Outline,
    outlineVariant = AetherColors.Outline,
    error = AetherColors.Danger,
)

private val Sans = FontFamily.SansSerif

/** Typografie-Skala: wenige, klar unterschiedene Stufen, leicht engere Laufweite bei großen Größen. */
private val AetherTypography = Typography(
    displayLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Light, fontSize = 88.sp, lineHeight = 92.sp, letterSpacing = (-2).sp),
    displayMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Light, fontSize = 56.sp, lineHeight = 60.sp, letterSpacing = (-1).sp),
    displaySmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 34.sp),
    headlineSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.1.sp),
    titleSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 12.5.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
    labelSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp),
)

private val AetherShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Dunkles Theme: angenehm als Dauer-Display und stromsparend auf OLED. */
@Composable
fun AetherTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AetherScheme, typography = AetherTypography, shapes = AetherShapes) {
        // Ohne Surface bliebe die Standard-Textfarbe Schwarz -> Überschriften/Uhr fast unsichtbar auf dunklem Grund.
        CompositionLocalProvider(LocalContentColor provides AetherColors.Text, content = content)
    }
}
