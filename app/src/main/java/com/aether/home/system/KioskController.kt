package com.aether.home.system

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.aether.home.AetherApp
import com.aether.home.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Dashboard-Modus (Echo-Show-artiger Dauerbetrieb):
 *  - Autostart nach dem Einschalten (braucht „Über anderen Apps einblenden“, sonst nur Hinweis).
 *  - Aether als Startbildschirm (Home-Taste führt zum Dashboard) – über einen standardmäßig
 *    deaktivierten Activity-Alias, den man hier ein-/ausschaltet. Android fragt danach, welcher
 *    Startbildschirm verwendet werden soll.
 */
class KioskController(private val context: Context) {

    private val homeAlias = ComponentName(context, "com.aether.home.HomeAlias")

    fun canAutostart(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun overlaySettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    val isHomeAvailable: Boolean
        get() = context.packageManager.getComponentEnabledSetting(homeAlias) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    /** true, wenn Aether gerade der Standard-Startbildschirm ist. */
    fun isDefaultHome(): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val info = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return info?.activityInfo?.packageName == context.packageName
    }

    fun setHomeAvailable(enabled: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            homeAlias,
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    /** Öffnet die Android-Auswahl des Startbildschirms. */
    fun homeSettingsIntent(): Intent =
        Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun launchDashboard() {
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }
    }
}

/**
 * Nach dem Einschalten / nach einem App-Update / bei Zeitumstellung:
 * Timer, Wecker und Erinnerungen neu planen und – falls gewünscht – das Dashboard starten.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as AetherApp).container
        container.household.rescheduleAll()
        container.nightDisplay.reschedule()
        val replaced = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!replaced && intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != "android.intent.action.QUICKBOOT_POWERON") return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                val s = container.settings.current()
                // Nach einem Update öffnet sich Aether immer wieder von selbst (wenn Android es erlaubt).
                if ((replaced || s.autostartOnBoot) && s.acceptedLegalVersion > 0 && container.kiosk.canAutostart()) {
                    container.kiosk.launchDashboard()
                }
            } finally {
                pending.finish()
            }
        }
    }
}
