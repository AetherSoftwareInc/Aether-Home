package com.aether.home.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureInPicture
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import com.aether.home.ui.components.IconBadge
import com.aether.home.ui.theme.Spacing
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.findActivity
import com.aether.home.ui.theme.AetherColors

/** Alle Laufzeit-Berechtigungen der App – mit Zweck, Status und Aktion. */
enum class AppPermission(val permission: String, val title: String, val purpose: String, val icon: ImageVector, val minSdk: Int = 1) {
    MICROPHONE(
        Manifest.permission.RECORD_AUDIO, "Mikrofon",
        "Für das Aktivierungswort „Aether“ und Spracheingaben – nur bei geöffneter App. Audio wird nicht gespeichert.",
        Icons.Rounded.Mic,
    ),
    LOCATION(
        Manifest.permission.ACCESS_COARSE_LOCATION, "Ungefährer Standort",
        "Optional für lokales Wetter. Übermittelt wird nur eine auf ca. 1 km gerundete Position.",
        Icons.Rounded.LocationOn,
    ),
    CONTACTS(
        Manifest.permission.READ_CONTACTS, "Kontakte",
        "Für WhatsApp, SMS und E-Mail per Name („schreib Anna …“). Nur lesen, nur bei Bedarf.",
        Icons.Rounded.Contacts,
    ),
    CALENDAR(
        Manifest.permission.READ_CALENDAR, "Kalender",
        "Für „Was steht heute an?“. Neue Termine legst du in der Kalender-App an – dafür ist keine Freigabe nötig.",
        Icons.Rounded.CalendarMonth,
    ),
    PHOTOS(
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE, "Fotos",
        "Für die lokale Bildersuche und Foto-Anhänge. Bilder werden nur auf dem Gerät analysiert.",
        Icons.Rounded.PhotoLibrary,
    ),
    CAMERA(
        Manifest.permission.CAMERA, "Kamera",
        "Nur für die optionale Anwesenheitserkennung (App-Starter). Keine Aufnahme, keine Speicherung, kein Upload.",
        Icons.Rounded.Videocam,
    ),
    NOTIFICATIONS(
        "android.permission.POST_NOTIFICATIONS", "Benachrichtigungen",
        "Zeigt an, wenn die Kamera-Erkennung aktiv ist oder ein Update bereitsteht.",
        Icons.Rounded.Notifications, minSdk = 33,
    ),
}

private const val PREFS = "permission_requests"

/**
 * Berechtigungs-Center. Unterscheidet:
 *  - erteilt
 *  - nicht erteilt -> "Erlauben" (System-Dialog)
 *  - dauerhaft abgelehnt -> "In Android-Einstellungen öffnen" (Dialog erscheint nicht mehr)
 */
@Composable
internal fun PermissionsSection() {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    // Nach Rückkehr aus den System-Einstellungen Status neu lesen.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    Text(
        "Aether fragt Berechtigungen erst, wenn eine Funktion sie wirklich braucht. Alles ist optional – ohne Freigaben funktioniert die App mit Texteingabe und manueller Ortswahl.",
        color = AetherColors.TextDim,
    )
    AppPermission.entries.filter { Build.VERSION.SDK_INT >= it.minSdk }.forEach { PermissionRow(it, refresh) { refresh++ } }

    Text("Besondere Zugriffe", style = MaterialTheme.typography.titleMedium)
    SpecialAccessRow(
        icon = Icons.Rounded.PictureInPicture,
        title = "Über anderen Apps einblenden",
        purpose = "Damit Aether bei Abwesenheit gestartete Apps minimieren und das Dashboard zurückholen kann.",
        granted = remember(refresh) { Settings.canDrawOverlays(context) },
        intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
    )
    SpecialAccessRow(
        icon = Icons.Rounded.SystemUpdate,
        title = "Updates installieren",
        purpose = "Erlaubt Aether, heruntergeladene App-Updates zu installieren (Android fragt jedes Mal nach).",
        granted = remember(refresh) { context.packageManager.canRequestPackageInstalls() },
        intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
    )

    Text("Automatisch erteilt (keine Abfrage nötig)", style = MaterialTheme.typography.titleMedium)
    InfoTable(
        listOf(
            "Internet" to "Wetter, Nachrichten, Stimmpakete, Online-KI",
            "Netzwerkstatus" to "Offline-Erkennung & Download nur über WLAN",
            "Vordergrund-Dienst" to "Sichtbare Benachrichtigung, solange die Kamera-Erkennung läuft",
        ),
    )
}

@Composable
private fun PermissionRow(p: AppPermission, refreshKey: Int, onChanged: () -> Unit) {
    val context = LocalContext.current
    val c = LocalAppContainer.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        prefs.edit().putBoolean(p.name, true).apply()
        c.wakeWord.refreshPermission()
        onChanged()
    }
    val granted = remember(refreshKey) { hasPermission(context, p.permission) }
    val askedBefore = prefs.getBoolean(p.name, false)
    val activity = context.findActivity()
    val permanentlyDenied = !granted && askedBefore && activity != null &&
        !ActivityCompat.shouldShowRequestPermissionRationale(activity, p.permission)

    PermissionCard(
        icon = p.icon, title = p.title, purpose = p.purpose, granted = granted,
        status = when {
            granted -> "Erteilt"
            permanentlyDenied -> "Abgelehnt – nur noch in den Android-Einstellungen änderbar"
            else -> "Nicht erteilt"
        },
    ) {
        when {
            granted -> OutlinedButton(onClick = { openAppSettings(context) }) { Text("Verwalten") }
            permanentlyDenied -> OutlinedButton(onClick = { openAppSettings(context) }) { Text("Einstellungen öffnen") }
            else -> OutlinedButton(onClick = { launcher.launch(p.permission) }) { Text("Erlauben") }
        }
    }
}

private fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

@Composable
private fun PermissionCard(icon: ImageVector, title: String, purpose: String, granted: Boolean, status: String, action: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AetherColors.Surface)
            .border(1.dp, AetherColors.Outline.copy(alpha = 0.6f), shape)
            .padding(Spacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, tint = if (granted) AetherColors.Ok else AetherColors.Accent)
        Spacer(Modifier.width(Spacing.m))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(purpose, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Icon(
                    if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
                    tint = if (granted) AetherColors.Ok else AetherColors.Warn, modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(status, color = if (granted) AetherColors.Ok else AetherColors.Warn, style = MaterialTheme.typography.labelMedium)
            }
        }
        Spacer(Modifier.width(Spacing.m))
        action()
    }
}

@Composable
private fun SpecialAccessRow(icon: ImageVector, title: String, purpose: String, granted: Boolean, intent: Intent) {
    val context = LocalContext.current
    PermissionCard(icon, title, purpose, granted, if (granted) "Erlaubt" else "Nicht erlaubt") {
        OutlinedButton(onClick = { runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) {
            Text(if (granted) "Verwalten" else "Erlauben")
        }
    }
}
