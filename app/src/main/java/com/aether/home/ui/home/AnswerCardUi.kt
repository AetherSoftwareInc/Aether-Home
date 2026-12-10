package com.aether.home.ui.home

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.FilterDrama
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aether.home.core.cards.AnswerCard
import com.aether.home.core.cards.CardKind
import com.aether.home.ui.components.IconBadge
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing

fun CardKind.vector(): ImageVector = when (this) {
    CardKind.WEATHER -> Icons.Rounded.FilterDrama
    CardKind.TIMER -> Icons.Rounded.Timer
    CardKind.LIST -> Icons.Rounded.Checklist
    CardKind.NOTES -> Icons.Rounded.EditNote
    CardKind.SYSTEM -> Icons.Rounded.MonitorHeart
    CardKind.NETWORK -> Icons.Rounded.Lan
    CardKind.TRANSIT -> Icons.Rounded.DirectionsBus
    CardKind.BRIEFING -> Icons.Rounded.WbSunny
    CardKind.CALENDAR -> Icons.Rounded.Event
    CardKind.DROP -> Icons.Rounded.Download
    CardKind.ROUTINE -> Icons.Rounded.Bolt
    CardKind.INFO -> Icons.Rounded.Info
    CardKind.IMAGE -> Icons.Rounded.Palette
    CardKind.VISION -> Icons.Rounded.Visibility
}

/** Bild aus dem App-Speicher verkleinert laden (nur so groß wie nötig – RAM sparen). */
@Composable
private fun rememberCardImage(path: String?, maxEdge: Int): androidx.compose.ui.graphics.ImageBitmap? {
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, path) {
        value = if (path == null) null else withContext(Dispatchers.IO) {
            runCatching {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
                android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
    }
    return image
}

/** Große, gut lesbare Antwort-Karte (Echo-Show-Stil) – oben rechts über dem Dashboard. */
@Composable
fun AnswerCardView(card: AnswerCard, onDismiss: () -> Unit, onAction: (String) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(28.dp)
    val big = card.kind == CardKind.IMAGE && card.imagePath != null
    val picture = rememberCardImage(card.imagePath, if (big) 1280 else 640)
    Column(
        modifier
            .widthIn(min = 360.dp, max = if (big) 880.dp else 560.dp)
            .background(AetherColors.SurfaceHigh.copy(alpha = 0.97f), shape)
            .border(1.dp, AetherColors.Accent.copy(alpha = 0.35f), shape)
            .clickable(onClick = onDismiss)
            .padding(Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(card.kind.vector(), size = 48.dp)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(card.title, style = MaterialTheme.typography.titleMedium, color = AetherColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (card.headline.isNotBlank()) {
                    Text(card.headline, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = AetherColors.Text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "Schließen", tint = AetherColors.TextDim) }
        }
        picture?.let { img ->
            Image(
                img,
                contentDescription = card.headline.ifBlank { card.title },
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = if (big) 440.dp else 200.dp)
                    .clip(RoundedCornerShape(18.dp)),
            )
        }
        card.lines.forEach { line ->
            Text(
                line,
                style = if (big) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleLarge,
                color = if (big) AetherColors.TextDim else AetherColors.Text,
                maxLines = if (card.kind == CardKind.VISION) 4 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (card.actions.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), modifier = Modifier.padding(top = Spacing.xs)) {
                card.actions.forEach { (label, cmd) -> FilledTonalButton(onClick = { onAction(cmd) }) { Text(label) } }
            }
        }
    }
}

/** Privatsphäre aktiv: roter Rahmen um den ganzen Bildschirm + deutliche Plakette (Tippen beendet). */
@Composable
fun PrivacyIndicator(onDisable: () -> Unit) {
    Box(Modifier.fillMaxSize().border(4.dp, AetherColors.Danger, RoundedCornerShape(4.dp))) {
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
                .background(AetherColors.Danger, RoundedCornerShape(50))
                .clickable(onClick = onDisable)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.MicOff, contentDescription = null, tint = AetherColors.Background, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Privatsphäre – Mikrofon & Kamera aus · Tippen zum Beenden", style = MaterialTheme.typography.labelLarge, color = AetherColors.Background, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Kompakte Zeile für Karten in Listen (Aether Fast Drop-Posteingang). */
@Composable
fun CardLine(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge, color = AetherColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
