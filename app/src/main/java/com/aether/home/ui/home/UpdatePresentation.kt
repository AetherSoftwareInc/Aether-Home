package com.aether.home.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.di.AppContainer
import com.aether.home.ui.theme.AetherColors
import com.aether.home.update.UpdateState

@Composable
internal fun UpdatePresentation(container: AppContainer, modifier: Modifier): Boolean {
    val update by container.updater.state.collectAsStateWithLifecycle()
    val store by container.connectors.store.collectAsStateWithLifecycle()
    val downloading = update as? UpdateState.Downloading
    val installing = update is UpdateState.Installing
    val finished = update is UpdateState.Finished
    val updatingSkills = store.items.any { it.entry.id in store.busy && it.installed != null }
    if (downloading == null && !installing && !updatingSkills && !finished) return false
    val progress by animateFloatAsState(downloading?.progress ?: if (finished) 1f else 0.99f, label = "update")
    val gradient = Brush.horizontalGradient(listOf(AetherColors.Accent, AetherColors.Accent2))
    Column(
        modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(shape = RoundedCornerShape(24.dp), color = AetherColors.SurfaceHigh, modifier = Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(when {
                    finished -> "Fertig"
                    updatingSkills && downloading == null && !installing -> "Skills werden aktualisiert"
                    else -> "Aether wird aktualisiert"
                },
                    style = MaterialTheme.typography.titleLarge)
                Text(downloading?.phase ?: if (installing) "Wird installiert · Bitte nicht ausschalten" else if (finished) "Aether ist bereit." else "Wird geprüft und eingespielt")
                downloading?.let {
                    Text("${(progress * 100).toInt()} %" + (it.secondsLeft?.let { seconds -> " · ca. ${seconds}s" } ?: ""))
                    Text("Bitte nicht ausschalten", color = AetherColors.TextDim)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(5.dp).background(AetherColors.SurfaceHighest)) {
            if (downloading == null && !installing && !finished) {
                androidx.compose.material3.LinearProgressIndicator(
                    modifier = Modifier.fillMaxSize(), color = AetherColors.Accent2, trackColor = AetherColors.SurfaceHighest,
                )
            } else Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(gradient))
        }
    }
    return true
}
