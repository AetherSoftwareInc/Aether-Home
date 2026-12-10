package com.aether.home.ui.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.household.HouseholdNotifications
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.LevelSelector
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.NoteRow
import com.aether.home.ui.components.SwitchRow
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import com.aether.home.voice.wakeword.WakeState
import kotlinx.coroutines.launch

/**
 * Dashboard-Modus: Dauer-Wake-Word, Autostart, Aether als Startbildschirm und die Freigaben,
 * die Timer und Wecker für pünktliches Klingeln brauchen.
 */
@Composable
internal fun DashboardSection() {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val s = rememberSettings()
    val wakeState by c.wakeWord.state.collectAsStateWithLifecycle()

    // Nach Rückkehr aus den Android-Einstellungen Status neu lesen.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val canAutostart = remember(refresh) { c.kiosk.canAutostart() }
    val homeAvailable = remember(refresh) { c.kiosk.isHomeAvailable }
    val isDefaultHome = remember(refresh) { c.kiosk.isDefaultHome() }
    val exact = remember(refresh) { c.household.scheduler.canScheduleExact() }
    val notifications = remember(refresh) { HouseholdNotifications.canPost(context) }
    val mediaAccess = remember(refresh) { c.nowPlaying.hasAccess().also { if (it) c.nowPlaying.refresh() } }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { c.wakeWord.refreshPermission(); refresh++ }

    AetherCard(title = "Wake-Word „Aether“", icon = Icons.Rounded.Hearing) {
        val offline = c.wakeWord.spotter.isAvailable
        NoteRow(
            if (offline) "Offline-Erkennung eingebaut: hört sparsam und komplett auf dem Gerät auf „Aether“."
            else "Offline-Erkennung nicht verfügbar${c.wakeWord.spotter.failureReason?.let { " ($it)" } ?: ""} – es wird die System-Spracherkennung genutzt.",
            if (offline) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
            if (offline) AetherColors.Ok else AetherColors.Warn,
        )
        Text("Status: ${wakeState.label}", color = AetherColors.TextDim)
        SwitchRow(
            "Wake-Word eingeschaltet", s.wakeWordEnabled,
            { on ->
                c.appScope.launch { c.settings.setWakeWordEnabled(on) }
                if (on && !c.wakeWord.hasMicPermission()) micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
        )
        SwitchRow(
            "Auch hören, wenn andere Apps offen sind", s.wakeWordBackground,
            { on -> c.appScope.launch { c.settings.setWakeWordBackground(on) } },
            subtitle = "Android zeigt dann dauerhaft eine Benachrichtigung mit Mikrofon-Symbol. Erkennt Aether das Wort im Hintergrund, holt es das Dashboard nach vorne (braucht „Über anderen Apps einblenden“).",
            enabled = s.wakeWordEnabled,
        )
        if (offline) {
            Text("Empfindlichkeit", color = AetherColors.TextDim)
            LevelSelector(
                (1..5).toList(), s.wakeSensitivity,
                { when (it) { 1 -> "Streng"; 2 -> "Zurückhaltend"; 3 -> "Normal"; 4 -> "Empfindlich"; else -> "Sehr empfindlich" } },
                { v -> c.appScope.launch { c.settings.setWakeSensitivity(v) } },
                description = { if (it <= 2) "Weniger Fehlauslösungen, „Aether“ deutlich sagen." else if (it >= 4) "Reagiert auch aus der Ferne – evtl. öfter versehentlich." else "Ausgewogen." },
            )
        }
        if (wakeState == WakeState.PAUSED_BY_POWER_MODE) {
            NoteRow("Im Energieprofil „Akku sparen“ ist das Dauer-Hören pausiert.", Icons.Rounded.Info)
        }
    }

    AetherCard(title = "Autostart", icon = Icons.Rounded.PowerSettingsNew) {
        SwitchRow(
            "Nach dem Einschalten starten", s.autostartOnBoot,
            { on -> c.appScope.launch { c.settings.setAutostartOnBoot(on) } },
            subtitle = "Ideal für ein fest montiertes Display oder Tablet in der Ladestation.",
        )
        if (s.autostartOnBoot && !canAutostart) {
            NoteRow("Android erlaubt den Autostart nur mit der Freigabe „Über anderen Apps einblenden“.", Icons.Rounded.WarningAmber, AetherColors.Warn)
            OutlinedButton(onClick = { runCatching { context.startActivity(c.kiosk.overlaySettingsIntent()) } }) { Text("Freigabe öffnen") }
        }
    }

    AetherCard(title = "Aether als Startbildschirm", icon = Icons.Rounded.Home) {
        SwitchRow(
            "Als Startbildschirm anbieten", homeAvailable,
            { on -> c.kiosk.setHomeAvailable(on); refresh++; if (on) runCatching { context.startActivity(c.kiosk.homeSettingsIntent()) } },
            subtitle = "Die Home-Taste führt dann immer zum Dashboard. Andere Apps bleiben über das Menü (App-Starter-Konnektor) erreichbar.",
        )
        if (homeAvailable) {
            NoteRow(
                if (isDefaultHome) "Aether ist der Standard-Startbildschirm." else "Noch nicht ausgewählt – in der Android-Auswahl „Aether Home“ wählen.",
                if (isDefaultHome) Icons.Rounded.CheckCircle else Icons.Rounded.Info,
                if (isDefaultHome) AetherColors.Ok else AetherColors.TextDim,
            )
            OutlinedButton(onClick = { runCatching { context.startActivity(c.kiosk.homeSettingsIntent()) } }) { Text("Startbildschirm wählen") }
        }
        NoteRow("Zurück zum alten Startbildschirm: Schalter ausschalten oder in den Android-Einstellungen eine andere Start-App wählen.", Icons.Rounded.Info)
    }

    AetherCard(title = "Timer & Wecker zuverlässig", icon = Icons.Rounded.Alarm) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            NoteRow(
                if (notifications) "Benachrichtigungen erlaubt – es klingelt auch, wenn Aether im Hintergrund ist." else "Benachrichtigungen aus – geklingelt wird nur, solange Aether sichtbar ist.",
                Icons.Rounded.Notifications,
                if (notifications) AetherColors.Ok else AetherColors.Warn,
            )
        }
        if (!notifications) {
            OutlinedButton(onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                else runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }) { Text("Benachrichtigungen erlauben") }
        }
        NoteRow(
            if (exact) "Exakte Weckzeiten erlaubt." else "„Wecker & Erinnerungen“ nicht erlaubt – Android kann einige Minuten später klingeln.",
            Icons.Rounded.Alarm,
            if (exact) AetherColors.Ok else AetherColors.Warn,
        )
        if (!exact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            OutlinedButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }) { Text("Freigabe öffnen") }
        }
    }

    AetherCard(title = "Läuft gerade", icon = Icons.Rounded.MusicNote) {
        NoteRow(
            if (mediaAccess) "Aether zeigt und steuert Musik aus anderen Apps (Spotify, YouTube Music, Podcasts …)."
            else "Ohne Freigabe zeigt die Karte nur Aethers eigenes Radio. Mit „Benachrichtigungszugriff“ sieht Aether, was in anderen Apps läuft – Benachrichtigungsinhalte werden dabei nicht gelesen.",
            Icons.Rounded.MusicNote,
            if (mediaAccess) AetherColors.Ok else AetherColors.TextDim,
        )
        OutlinedButton(onClick = { runCatching { context.startActivity(c.nowPlaying.accessSettingsIntent()) } }) {
            Text(if (mediaAccess) "Freigabe verwalten" else "Zugriff erlauben")
        }
    }
}
