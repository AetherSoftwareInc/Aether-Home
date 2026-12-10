package com.aether.home.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.text.font.FontFamily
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
import com.aether.home.update.blocksInteraction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun UpdatePresentation(container: AppContainer, modifier: Modifier): Boolean {
    val update by container.updater.state.collectAsStateWithLifecycle()
    val store by container.connectors.store.collectAsStateWithLifecycle()
    val finished = update is UpdateState.Finished
    val updatingSkills = store.items.any { it.entry.id in store.busy && it.installed != null }
    if (update.blocksInteraction || (!updatingSkills && !finished)) return false
    val progress by animateFloatAsState(if (finished) 1f else 0f, label = "update")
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
                    updatingSkills -> "Skills werden aktualisiert"
                    else -> "Aether wird aktualisiert"
                },
                    style = MaterialTheme.typography.titleLarge)
                Text(if (finished) "Aether ist bereit." else "Wird geprüft und eingespielt")
            }
        }
        Box(Modifier.fillMaxWidth().height(5.dp).background(AetherColors.SurfaceHighest)) {
            if (!finished) {
                androidx.compose.material3.LinearProgressIndicator(
                    modifier = Modifier.fillMaxSize(), color = AetherColors.Accent2, trackColor = AetherColors.SurfaceHighest,
                )
            } else Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(gradient))
        }
    }
    return true
}

@Composable
internal fun AetherUpgradeDialog(update: UpdateState) {
    val download = update as? UpdateState.Downloading
    val version = when (update) {
        is UpdateState.Downloading -> update.manifest.versionName
        is UpdateState.Installing -> update.manifest.versionName
        else -> return
    }
    val original = download?.progress ?: 0f
    val progress by animateFloatAsState(original, label = "update progress")
    val gradient = Brush.verticalGradient(listOf(AetherColors.SurfaceHigh, AetherColors.Background))

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(gradient).padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(shape = RoundedCornerShape(24.dp), color = AetherColors.AccentDim) {
                    Icon(Icons.Rounded.SystemUpdate, null, Modifier.padding(14.dp).size(28.dp), tint = AetherColors.Accent)
                }
                Text("Aether Home $version", style = MaterialTheme.typography.headlineSmall)
                Text(
                    download?.phase ?: "Update wird installiert",
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = AetherColors.TextDim,
                )
                if (download != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                        color = AetherColors.Accent,
                        trackColor = AetherColors.SurfaceHighest,
                    )
                    val time = download.secondsLeft?.let {
                        if (it >= 60) " · ca. ${(it + 59) / 60} Min." else " · ca. $it Sek."
                    }.orEmpty()
                    Text("${(progress * 100).toInt()} %$time", style = MaterialTheme.typography.labelLarge)
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                        color = AetherColors.Accent,
                        trackColor = AetherColors.SurfaceHighest,
                    )
                    Text("Bestätige die Installation, sobald Android danach fragt.", color = AetherColors.TextDim)
                }
                Text("Bitte lass das Gerät eingeschaltet.", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun UpdatedLaunchDialog(
    container: AppContainer,
    settingsLoaded: Boolean,
    animationsEnabled: Boolean,
    onFinished: () -> Unit,
) {
    val skillsReady by container.connectors.initialized.collectAsStateWithLifecycle()
    val skills by container.connectors.installed.collectAsStateWithLifecycle()
    val link by container.link.ui.collectAsStateWithLifecycle()
    val complete by rememberUpdatedState(onFinished)
    var visibleChecks by remember { mutableIntStateOf(if (animationsEnabled) 1 else 4) }
    LaunchedEffect(animationsEnabled) {
        if (animationsEnabled) {
            repeat(3) {
                kotlinx.coroutines.delay(750)
                visibleChecks++
            }
            kotlinx.coroutines.delay(9_750)
        } else {
            kotlinx.coroutines.delay(750)
        }
        complete()
    }
    val dropStatus = when {
        !settingsLoaded -> "Lädt …"
        !link.enabled -> "Deaktiviert"
        link.error != null -> "WLAN prüfen"
        link.searching -> "Sucht Geräte …"
        link.running -> "Bereit"
        else -> "Startet …"
    }
    val checks = listOf(
        "App-Dateien" to "Version ${container.updater.installedVersion}",
        "Einstellungen" to if (settingsLoaded) "Bereit" else "Lädt …",
        "Konnektoren und Skills" to if (skillsReady) "${skills.size} installiert" else "Lädt …",
        "Aether Fast Drop" to dropStatus,
    )
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        val glow = Brush.radialGradient(listOf(AetherColors.SurfaceHigh, AetherColors.Background))
        Box(Modifier.fillMaxSize().background(glow), contentAlignment = Alignment.Center) {
            Column(
                Modifier.padding(16.dp).widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                    if (animationsEnabled) {
                        CircularProgressIndicator(
                            modifier = Modifier.fillMaxSize(),
                            color = AetherColors.Accent,
                            strokeWidth = 3.dp,
                            trackColor = AetherColors.SurfaceHighest,
                        )
                    }
                    Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(24.dp), tint = AetherColors.Accent2)
                }
                Text("AETHER", color = AetherColors.Text, style = MaterialTheme.typography.headlineMedium)
                Text("Aether-System wird geladen", color = AetherColors.TextDim)
                Surface(shape = RoundedCornerShape(18.dp), color = AetherColors.Surface) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        checks.take(visibleChecks).forEach { (component, status) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(component, Modifier.weight(1f), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                Text(status, color = AetherColors.TextDim, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
