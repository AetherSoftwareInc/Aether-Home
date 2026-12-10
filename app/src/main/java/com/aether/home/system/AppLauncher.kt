package com.aether.home.system

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import com.aether.home.core.connectors.StoreSearch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LaunchableApp(val packageName: String, val label: String)

enum class LaunchMode(val id: String, val label: String) {
    PIP_DASHBOARD("pip_dashboard", "Vollbild + Mini-Dashboard"),
    FLOATING("floating", "Schwebendes Fenster"),
    FULLSCREEN("fullscreen", "Vollbild"),
    ;

    companion object {
        fun of(id: String?): LaunchMode = entries.firstOrNull { it.id == id } ?: PIP_DASHBOARD
    }
}

sealed interface LaunchOutcome {
    data class Started(val app: LaunchableApp, val mode: LaunchMode, val note: String? = null) : LaunchOutcome
    data class NotFound(val query: String) : LaunchOutcome
    data class Failed(val reason: String) : LaunchOutcome
}

/**
 * App-Starter für den Dashboard-Betrieb (Echo-Show-artig):
 *  - PIP_DASHBOARD: Aether schrumpft zum Mini-Dashboard (Uhr/Wetter) und die App läuft im Vollbild
 *  - FLOATING: schwebendes Fenster (nur auf Geräten mit Freiform-Fenstern, sonst automatisch PIP_DASHBOARD)
 *  - FULLSCREEN: normal starten
 * Gestartete Apps gelten als „temporäre Ansichten“ und werden bei Abwesenheit minimiert.
 */
class AppLauncher(
    private val context: Context,
    private val bridge: ActivityBridge,
    private val scope: CoroutineScope,
) {
    private val pm: PackageManager = context.packageManager
    private var cache: Pair<Long, List<LaunchableApp>>? = null

    private val _temporary = MutableStateFlow<List<String>>(emptyList())
    /** Über Aether gestartete Apps seit der letzten Rückkehr zum Dashboard. */
    val temporaryApps: StateFlow<List<String>> = _temporary.asStateFlow()

    suspend fun apps(): List<LaunchableApp> = withContext(Dispatchers.IO) {
        cache?.takeIf { System.currentTimeMillis() - it.first < 60_000 }?.let { return@withContext it.second }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
            .map { LaunchableApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
        cache = System.currentTimeMillis() to list
        list
    }

    /** Findet eine App über ihren Namen („YouTube“, „spotify“) oder Paketnamen. */
    suspend fun find(query: String): LaunchableApp? {
        val all = apps()
        all.firstOrNull { it.packageName == query.trim() }?.let { return it }
        val q = StoreSearch.fold(query)
        if (q.isEmpty()) return null
        return all.firstOrNull { StoreSearch.fold(it.label) == q }
            ?: all.firstOrNull { StoreSearch.fold(it.label).startsWith(q) }
            ?: all.firstOrNull { StoreSearch.fold(it.label).contains(q) }
            ?: all.firstOrNull { it.packageName.contains(q.replace(" ", "")) }
    }

    fun supportsFloatingWindows(): Boolean =
        pm.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT) ||
            Settings.Global.getInt(context.contentResolver, "enable_freeform_support", 0) == 1

    fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(context)

    suspend fun launch(packageName: String, mode: LaunchMode): LaunchOutcome {
        val app = apps().firstOrNull { it.packageName == packageName }
            ?: LaunchableApp(packageName, packageName)
        val intent = pm.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return LaunchOutcome.NotFound(packageName)
        _temporary.update { (it + packageName).distinct() }
        return withContext(Dispatchers.Main) {
            try {
                when {
                    mode == LaunchMode.FLOATING && supportsFloatingWindows() -> {
                        val metrics = context.resources.displayMetrics
                        val w = metrics.widthPixels
                        val h = metrics.heightPixels
                        val bounds = Rect(w / 5, h / 6, w * 4 / 5, h * 5 / 6)
                        val options = ActivityOptions.makeBasic().setLaunchBounds(bounds)
                        intent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
                        context.startActivity(intent, options.toBundle())
                        LaunchOutcome.Started(app, LaunchMode.FLOATING)
                    }
                    mode == LaunchMode.FULLSCREEN -> {
                        context.startActivity(intent)
                        LaunchOutcome.Started(app, LaunchMode.FULLSCREEN)
                    }
                    else -> {
                        // Erst Mini-Dashboard (solange Aether sichtbar ist), dann die App.
                        val pip = bridge.enterPip()
                        scope.launch(Dispatchers.Main) {
                            if (pip) delay(350)
                            runCatching { context.startActivity(intent) }
                        }
                        val note = when {
                            mode == LaunchMode.FLOATING -> "Dieses Gerät unterstützt keine schwebenden Fenster – Aether bleibt als Mini-Dashboard sichtbar."
                            !pip -> "Bild-im-Bild ist hier nicht verfügbar – App startet im Vollbild."
                            else -> null
                        }
                        LaunchOutcome.Started(app, if (pip) LaunchMode.PIP_DASHBOARD else LaunchMode.FULLSCREEN, note)
                    }
                }
            } catch (e: Exception) {
                LaunchOutcome.Failed(e.message ?: "Start fehlgeschlagen")
            }
        }
    }

    /** Temporäre Ansichten schließen: Dashboard nach vorne, gestartete Apps in den Hintergrund. */
    fun returnToDashboard() {
        _temporary.value = emptyList()
        bridge.bringDashboardToFront()
    }

    fun overlaySettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    companion object {
        val isPipSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    }
}
