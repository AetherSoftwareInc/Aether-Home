package com.aether.home.ui.onboarding

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aether.home.ui.components.LocalPowerProfile
import com.aether.home.ui.components.motion
import com.aether.home.ui.theme.AetherColors

/**
 * Kompaktes Onboarding im Querformat:
 *  links  – Begrüßung + die drei wichtigsten Punkte,
 *  rechts – Rechtstexte als Karten: Kurzfassung sichtbar, Volltext per Button aufklappbar,
 *  unten  – "Ich habe verstanden".
 * Sanfte Einblend-Animation (gestaffelt), im Energiesparmodus ohne Animation.
 */
@Composable
fun OnboardingScreen(isRevisit: Boolean, onAccept: () -> Unit, onClose: () -> Unit) {
    val profile = LocalPowerProfile.current
    val appear = remember { MutableTransitionState(false) }.apply { targetState = true }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    if (isRevisit) BackHandler(onBack = onClose)

    Row(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(AetherColors.Background, AetherColors.Surface)))
            .padding(horizontal = 40.dp, vertical = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(36.dp),
    ) {
        AnimatedVisibility(
            visibleState = appear,
            modifier = Modifier.weight(0.85f).fillMaxHeight(),
            enter = fadeIn(profile.motion(600)) + slideInHorizontally(profile.motion(600)) { -it / 8 },
        ) {
            Column(verticalArrangement = Arrangement.Center) {
                Text("AETHER", fontSize = 44.sp, letterSpacing = 10.sp, color = AetherColors.Accent)
                Text("Home Command Center", style = MaterialTheme.typography.titleMedium, color = AetherColors.TextDim)
                Spacer(Modifier.height(28.dp))
                Text(
                    if (isRevisit) "Nutzungsregeln & Datenschutz" else "Bevor es losgeht – kurz und ehrlich:",
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(Modifier.height(16.dp))
                Highlight(Icons.Rounded.Shield, "Kein Tracking, keine Werbung, kein Konto.")
                Highlight(Icons.Rounded.VerifiedUser, "Eingaben werden lokal auf Beleidigung, Hass & Spam geprüft.")
                Highlight(Icons.Rounded.Mic, "Mikrofon & Standort nur nach deiner Freigabe.")
            }
        }

        AnimatedVisibility(
            visibleState = appear,
            modifier = Modifier.weight(1.15f).fillMaxHeight(),
            enter = fadeIn(profile.motion(700, delayMs = 150)) + slideInVertically(profile.motion(700, delayMs = 150)) { it / 10 },
        ) {
            Column(Modifier.fillMaxSize()) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LegalTexts.sections.forEach { section ->
                        LegalSectionCard(
                            section = section,
                            expanded = expandedId == section.id,
                            onToggle = { expandedId = if (expandedId == section.id) null else section.id },
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Version ${LegalTexts.VERSION} · Stand ${LegalTexts.LAST_UPDATED}",
                        style = MaterialTheme.typography.bodySmall,
                        color = AetherColors.TextDim,
                        modifier = Modifier.weight(1f),
                    )
                    if (isRevisit) TextButton(onClick = onClose) { Text("Schließen") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onAccept, modifier = Modifier.height(52.dp)) {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Ich habe verstanden", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun Highlight(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        com.aether.home.ui.components.IconBadge(icon, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun LegalSectionCard(section: LegalSection, expanded: Boolean, onToggle: () -> Unit) {
    val profile = LocalPowerProfile.current
    Surface(shape = RoundedCornerShape(18.dp), color = AetherColors.SurfaceHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(section.icon, contentDescription = null, tint = AetherColors.Accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(section.title, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(6.dp))
            section.summary.forEach { line ->
                Text("•  $line", style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim)
            }
            TextButton(onClick = onToggle, modifier = Modifier.padding(top = 2.dp)) {
                Text(if (expanded) "Volltext ausblenden" else "Volltext anzeigen")
                Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null)
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(profile.motion(280)) + fadeIn(profile.motion(280)),
                exit = shrinkVertically(profile.motion(220)) + fadeOut(profile.motion(180)),
            ) {
                Text(
                    section.fullText,
                    style = MaterialTheme.typography.bodySmall,
                    color = AetherColors.Text,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
                )
            }
        }
    }
}
