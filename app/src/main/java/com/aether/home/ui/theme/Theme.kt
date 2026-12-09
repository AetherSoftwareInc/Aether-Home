package com.aether.home.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AetherColors {
    val Background = Color(0xFF0A0E14)
    val Surface = Color(0xFF121925)
    val SurfaceHigh = Color(0xFF1A2333)
    val Accent = Color(0xFF5CE1E6)
    val Accent2 = Color(0xFF9D8CFF)
    val Text = Color(0xFFEAF0F7)
    val TextDim = Color(0xFF9AA7B8)
    val Danger = Color(0xFFFF6B6B)
    val Ok = Color(0xFF6EE7A8)
    val Warn = Color(0xFFFFC66D)
}

private val AetherScheme = darkColorScheme(
    primary = AetherColors.Accent,
    onPrimary = Color(0xFF00252B),
    secondary = AetherColors.Accent2,
    onSecondary = Color(0xFF1A1240),
    background = AetherColors.Background,
    onBackground = AetherColors.Text,
    surface = AetherColors.Surface,
    onSurface = AetherColors.Text,
    surfaceVariant = AetherColors.SurfaceHigh,
    onSurfaceVariant = AetherColors.TextDim,
    surfaceContainer = AetherColors.SurfaceHigh,
    error = AetherColors.Danger,
)

/** Dunkles Theme: angenehm als Dauer-Display und stromsparend auf OLED. */
@Composable
fun AetherTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AetherScheme, typography = Typography(), content = content)
}
