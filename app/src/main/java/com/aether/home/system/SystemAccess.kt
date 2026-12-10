package com.aether.home.system

import android.app.NotificationManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils

/**
 * Device-Admin-Empfänger. Einzige Richtlinie: „Bildschirm sperren“ (force-lock) – Aether kann damit
 * auf Zuruf/in Routinen sperren. Keine Löschung, kein Passwortzwang, keine Fernsteuerung.
 * Deaktivieren: Einstellungen → Systemverwaltung (oder Android: Sicherheit → Geräteadministratoren).
 */
class AetherAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "Aether kann den Bildschirm dann nicht mehr per Sprachbefehl sperren."
}

/** Eine Systemfreigabe im geführten Assistenten. */
enum class SystemGrant(val title: String, val why: String) {
    DEVICE_ADMIN("Geräteadministrator", "Bildschirm per Sprache oder Routine sperren („Gute Nacht“)."),
    OVERLAY("Über anderen Apps einblenden", "Mini-Dashboard (Bild-im-Bild) und Dashboard nach Abwesenheit nach vorne holen."),
    WRITE_SETTINGS("Systemeinstellungen ändern", "Helligkeit per Sprache und im Nachtmodus anpassen."),
    DND("Nicht stören", "„Nicht stören“ in Routinen ein- und ausschalten."),
    ACCESSIBILITY("Bedienungshilfe", "Auf Wunsch in WhatsApp/Messenger automatisch auf „Senden“ tippen und den Bildschirm ohne Admin sperren."),
    BATTERY("Akku-Optimierung aus", "Samsung/One UI beendet Aether sonst im Dauerbetrieb (Wake-Word, Wecker, Aether Fast Drop)."),
}

class SystemAccess(private val context: Context) {

    private val dpm = context.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(context, AetherAdminReceiver::class.java)

    fun isGranted(g: SystemGrant): Boolean = when (g) {
        SystemGrant.DEVICE_ADMIN -> isAdmin()
        SystemGrant.OVERLAY -> Settings.canDrawOverlays(context)
        SystemGrant.WRITE_SETTINGS -> Settings.System.canWrite(context)
        SystemGrant.DND -> context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        SystemGrant.ACCESSIBILITY -> accessibilityEnabled()
        SystemGrant.BATTERY -> context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }

    fun states(): Map<SystemGrant, Boolean> = SystemGrant.entries.associateWith { runCatching { isGranted(it) }.getOrDefault(false) }

    /** Intent zur passenden Android-Seite (Aufruf aus einer Activity). */
    fun intentFor(g: SystemGrant): Intent = when (g) {
        SystemGrant.DEVICE_ADMIN -> Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Damit Aether den Bildschirm auf Zuruf sperren kann („Bildschirm sperren“, Routine „Gute Nacht“). Aether nutzt nur diese eine Funktion.")
        SystemGrant.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri())
        SystemGrant.WRITE_SETTINGS -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkgUri())
        SystemGrant.DND -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
        SystemGrant.ACCESSIBILITY -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        SystemGrant.BATTERY -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri())
    }

    /** Ersatz, falls die direkte Seite auf einem Gerät fehlt. */
    fun fallbackIntent(): Intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri())

    /** Samsung: „Akku → Hintergrundnutzung → Nie in Standby“ – nicht direkt aufrufbar, nur Hinweis. */
    val isSamsung: Boolean get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    private fun pkgUri() = Uri.parse("package:${context.packageName}")

    fun isAdmin(): Boolean = runCatching { dpm.isAdminActive(admin) }.getOrDefault(false)

    fun removeAdmin() { runCatching { dpm.removeActiveAdmin(admin) } }

    private fun accessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(context, AetherAccessibilityService::class.java).flattenToString()
        val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
        return splitter.any { it.equals(me, ignoreCase = true) }
    }

    // ── Aktionen ──

    /** Bildschirm sperren: Geräteadministrator, sonst Bedienungshilfe (Android 9+). */
    fun lockScreen(): Boolean {
        if (isAdmin()) return runCatching { dpm.lockNow(); true }.getOrDefault(false)
        return AetherAccessibilityService.lockScreen()
    }

    fun setDoNotDisturb(on: Boolean): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) return false
        // PRIORITY statt NONE: Wecker und Aether-Alarme kommen weiterhin durch.
        return runCatching {
            nm.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
            true
        }.getOrDefault(false)
    }

    /** Helligkeit 0–100 % (schaltet die automatische Helligkeit aus). */
    fun setBrightness(percent: Int): Boolean {
        if (!Settings.System.canWrite(context)) return false
        return runCatching {
            val cr = context.contentResolver
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (percent.coerceIn(1, 100) * 255 / 100))
            true
        }.getOrDefault(false)
    }

    fun adjustBrightness(deltaPercent: Int): Boolean {
        val current = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        return setBrightness((current * 100 + 127) / 255 + deltaPercent)
    }

    fun setAutoBrightness(): Boolean {
        if (!Settings.System.canWrite(context)) return false
        return runCatching {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            true
        }.getOrDefault(false)
    }
}
