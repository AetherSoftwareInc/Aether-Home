package com.aether.home.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.aether.home.assistant.AssistantStatus
import com.aether.home.core.ai.DeviceMode
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing

/** Auswahl beim ersten Start (und im Menü): stationär (Echo-Show) oder mobil (Haupt-Smartphone). */
@Composable
fun DeviceModeChooser(suggested: DeviceMode, current: DeviceMode?, ramText: String, onChoose: (DeviceMode) -> Unit, onDismiss: (() -> Unit)? = null) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.82f)).clickable(enabled = onDismiss != null) { onDismiss?.invoke() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 900.dp).clip(RoundedCornerShape(28.dp)).background(AetherColors.Surface).clickable(enabled = false) {}.padding(Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Text("Wie nutzt du dieses Gerät?", style = MaterialTheme.typography.headlineSmall)
            Text("$ramText – du kannst den Modus jederzeit im Menü oben rechts wechseln.", style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                DeviceMode.entries.forEach { mode ->
                    val selected = current == mode
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
                            .background(if (selected) AetherColors.AccentDim else AetherColors.SurfaceHigh)
                            .border(1.dp, if (mode == suggested) AetherColors.Accent else AetherColors.Outline, RoundedCornerShape(20.dp))
                            .clickable { onChoose(mode) }
                            .padding(Spacing.l),
                        verticalArrangement = Arrangement.spacedBy(Spacing.s),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (mode == DeviceMode.STATIONARY) Icons.Rounded.Tv else Icons.Rounded.PhoneAndroid, null, tint = AetherColors.Accent, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(Spacing.s))
                            Text(mode.label, style = MaterialTheme.typography.titleMedium)
                        }
                        Text(mode.description, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                        if (mode == suggested) Text("Empfohlen für dieses Gerät", style = MaterialTheme.typography.labelMedium, color = AetherColors.Accent)
                    }
                }
            }
        }
    }
}

/**
 * Dezenter Lichtbalken am unteren Rand (wie bei smarten Lautsprechern):
 * Zuhören = Türkis, pulsierend · Denken = Violett, wandernd · Sprechen = Türkis/Violett, atmend.
 */
@Composable
fun AssistantLightBar(status: AssistantStatus, modifier: Modifier = Modifier) {
    AnimatedVisibility(status != AssistantStatus.IDLE, modifier = modifier, enter = fadeIn(tween(150)), exit = fadeOut(tween(400))) {
        val t = rememberInfiniteTransition(label = "light")
        val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(if (status == AssistantStatus.THINKING) 900 else 1400), RepeatMode.Reverse), label = "phase")
        val colors = when (status) {
            AssistantStatus.LISTENING -> listOf(AetherColors.Accent.copy(alpha = 0.2f), AetherColors.Accent, AetherColors.Accent.copy(alpha = 0.2f))
            AssistantStatus.THINKING -> listOf(AetherColors.Accent2.copy(alpha = 0.1f), AetherColors.Accent2, AetherColors.Accent.copy(alpha = 0.3f), AetherColors.Accent2.copy(alpha = 0.1f))
            else -> listOf(AetherColors.Accent2.copy(alpha = 0.3f), AetherColors.Accent, AetherColors.Accent2, AetherColors.Accent.copy(alpha = 0.3f))
        }
        val alpha = when (status) {
            AssistantStatus.LISTENING -> 0.55f + 0.45f * phase
            AssistantStatus.SPEAKING -> 0.7f + 0.3f * phase
            else -> 0.9f
        }
        Box(Modifier.fillMaxWidth().height(6.dp).alpha(alpha)) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        colors,
                        startX = if (status == AssistantStatus.THINKING) -600f + 1800f * phase else 0f,
                        endX = if (status == AssistantStatus.THINKING) 600f + 1800f * phase else Float.POSITIVE_INFINITY,
                    ),
                ),
            )
        }
    }
}
