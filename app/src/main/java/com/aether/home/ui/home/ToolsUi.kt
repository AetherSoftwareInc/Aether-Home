package com.aether.home.ui.home

import android.app.Activity
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.Color as AColor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.assistant.AssistantViewModel
import com.aether.home.core.tools.Focus
import com.aether.home.core.tools.WifiQr
import com.aether.home.di.AppContainer
import com.aether.home.ui.components.AetherIcons
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay

/** Schnell-Kacheln unter dem Dashboard: ein Tipp statt eines Sprachbefehls. */
@Composable
fun QuickTilesRow(c: AppContainer, vm: AssistantViewModel, modifier: Modifier = Modifier, scrollable: Boolean = false) {
    val s by c.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val st = s ?: return
    val focusEnd by c.focus.endsAt.collectAsStateWithLifecycle()
    val now = rememberTicker(active = focusEnd > 0)
    val focusLeft = (focusEnd - now).coerceAtLeast(0)
    // Handy-Hochformat: feste Breite + seitlich wischbar statt sieben gequetschter Kacheln.
    val rowMod = if (scrollable) modifier.fillMaxWidth().height(52.dp).horizontalScroll(rememberScrollState())
    else modifier.fillMaxWidth().height(52.dp)
    Row(rowMod, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        val w = if (scrollable) Modifier.width(132.dp) else Modifier.weight(1f)
        Tile("Licht aus", AetherIcons.named("lightbulb"), w) { vm.submit("Mach das Licht aus") }
        Tile("Musik", AetherIcons.named("play_pause"), w) { vm.submit("Musik pausieren") }
        Tile("Kamera", AetherIcons.named("visibility"), w, enabled = !st.privacyMode) { vm.submit("Was siehst du?") }
        Tile(
            if (focusLeft > 0) "Fokus ${Focus.clock(focusLeft)}" else "Fokus",
            AetherIcons.named("focus"), w, active = focusLeft > 0,
        ) { vm.toggleFocus() }
        Tile("Gäste-WLAN", AetherIcons.named("wifi"), w) { vm.showGuestWifi() }
        Tile("Privat", AetherIcons.named("sensors_off"), w, active = st.privacyMode, activeColor = AetherColors.Danger) { vm.setPrivacy(!st.privacyMode) }
        Tile(if (st.guestMode) "Gast an" else "Gast", AetherIcons.named("guest"), w, active = st.guestMode, activeColor = AetherColors.Warn) { vm.setGuestMode(!st.guestMode) }
    }
}

@Composable
private fun Tile(
    label: String,
    icon: ImageVector,
    modifier: Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    activeColor: Color = AetherColors.Accent,
    onClick: () -> Unit,
) {
    val bg = if (active) activeColor.copy(alpha = 0.22f) else AetherColors.Surface
    val fg = when {
        !enabled -> AetherColors.TextFaint
        active -> activeColor
        else -> AetherColors.Text
    }
    Row(
        modifier.fillMaxHeight()
            .background(bg, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Sekundentakt nur, solange etwas läuft (spart Akku). */
@Composable
private fun rememberTicker(active: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        now = System.currentTimeMillis()
        while (active) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** Großer Fokus-Countdown oben rechts (auf jedem Bildschirm). */
@Composable
fun FocusBadge(c: AppContainer, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val end by c.focus.endsAt.collectAsStateWithLifecycle()
    val now = rememberTicker(active = end > 0)
    val left = end - now
    if (end <= 0 || left <= 0) return
    Row(
        modifier.padding(top = 6.dp, end = 12.dp)
            .background(AetherColors.AccentDim, RoundedCornerShape(50))
            .clickable(onClick = onStop)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AetherIcons.named("focus"), contentDescription = null, tint = AetherColors.Accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Fokus ${Focus.clock(left)}", color = AetherColors.Text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

/** Gastprofil: gelber Hinweis oben links. */
@Composable
fun GuestBadge(onTap: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.padding(top = 6.dp, start = 12.dp)
            .background(AetherColors.Warn, RoundedCornerShape(50))
            .clickable(onClick = onTap)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AetherIcons.named("guest"), contentDescription = null, tint = AetherColors.Background, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Gastprofil · Tippen zum Entsperren", color = AetherColors.Background, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

/** Gäste-WLAN als QR-Code (Standardformat, scannbar mit jeder Handykamera). */
@Composable
fun GuestWifiDialog(ssid: String, password: String, hidden: Boolean, onDismiss: () -> Unit) {
    val qr = remember(ssid, password, hidden) { qrBitmap(WifiQr.payload(ssid, password, hidden), 720) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Gäste-WLAN") },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xl)) {
                Box(Modifier.size(280.dp).background(Color.White, RoundedCornerShape(12.dp)).padding(12.dp)) {
                    if (qr != null) Image(qr.asImageBitmap(), contentDescription = "QR-Code fürs Gäste-WLAN", modifier = Modifier.fillMaxWidth())
                }
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text("Netz", color = AetherColors.TextDim, style = MaterialTheme.typography.labelLarge)
                    Text(ssid, color = AetherColors.Text, style = MaterialTheme.typography.headlineSmall)
                    if (password.isNotEmpty()) {
                        Text("Passwort", color = AetherColors.TextDim, style = MaterialTheme.typography.labelLarge)
                        Text(password, color = AetherColors.Text, style = MaterialTheme.typography.titleLarge)
                    }
                    Text("Kamera aufs Handy, QR scannen – fertig.", color = AetherColors.TextDim, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}

internal fun qrBitmap(text: String, size: Int): Bitmap? = runCatching {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8"))
    val px = IntArray(size * size) { i -> if (m[i % size, i / size]) AColor.BLACK else AColor.WHITE }
    Bitmap.createBitmap(px, size, size, Bitmap.Config.RGB_565)
}.getOrNull()

/**
 * ProfileGate: Gastprofil nur mit der Displaysperre des Geräts (PIN, Muster, Fingerabdruck) beenden.
 * Ohne eingerichtete Sperre wird direkt entsperrt (mit Hinweis).
 */
@Composable
fun ProfileGate(vm: AssistantViewModel) {
    val request by vm.unlockRequest.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        vm.onGuestUnlock(ok = r.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(request) {
        if (!request) return@LaunchedEffect
        val km = context.getSystemService(KeyguardManager::class.java)
        @Suppress("DEPRECATION")
        val intent = if (km?.isDeviceSecure == true) km.createConfirmDeviceCredentialIntent("Privates Aether-Profil", "Zum Beenden des Gastprofils entsperren") else null
        if (intent == null) vm.onGuestUnlock(ok = false, noLock = true)
        else runCatching { launcher.launch(intent) }.onFailure { vm.onGuestUnlock(ok = false) }
    }
}
