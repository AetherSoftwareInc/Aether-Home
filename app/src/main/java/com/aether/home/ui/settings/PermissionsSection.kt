package com.aether.home.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
enum class AppPermission(val permission: String, val title: String, val purpose: String) {
    MICROPHONE(
        Manifest.permission.RECORD_AUDIO,
        "Mikrofon",
        "Für das Aktivierungswort „Aether“ und Spracheingaben – nur bei geöffneter App. Audio wird nicht gespeichert.",
    ),
    LOCATION(
        Manifest.permission.ACCESS_COARSE_LOCATION,
        "Ungefährer Standort",
        "Optional für lokales Wetter. Übermittelt wird nur eine auf ca. 1 km gerundete Position.",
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
    var refresh by remember { mutableIntStateOf(0) }
    // Nach Rückkehr aus den System-Einstellungen Status neu lesen.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    Text(
        "Aether fragt Berechtigungen erst, wenn eine Funktion sie wirklich braucht. Alles ist optional – ohne Freigaben funktioniert die App mit Texteingabe und manueller Ortswahl.",
        color = AetherColors.TextDim,
    )
    AppPermission.entries.forEach { PermissionRow(it, refresh) { refresh++ } }

    Text("Automatisch erteilt (keine Abfrage nötig)", style = MaterialTheme.typography.titleMedium)
    InfoTable(
        listOf(
            "Internet" to "Wetter, Nachrichten, Stimmpakete, Online-KI",
            "Netzwerkstatus" to "Offline-Erkennung & Download nur über WLAN",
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

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AetherColors.SurfaceHigh)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(p.title, style = MaterialTheme.typography.titleMedium)
            Text(p.purpose, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
            Text(
                when {
                    granted -> "✓ Erteilt"
                    permanentlyDenied -> "Abgelehnt – nur noch in den Android-Einstellungen änderbar"
                    else -> "Nicht erteilt"
                },
                color = if (granted) AetherColors.Ok else AetherColors.Warn,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Spacer(Modifier.width(12.dp))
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
