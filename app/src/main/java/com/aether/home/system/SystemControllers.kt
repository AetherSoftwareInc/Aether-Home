package com.aether.home.system

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.aether.home.core.power.PowerMode
import com.aether.home.core.power.PowerPolicy
import com.aether.home.core.power.PowerProfile
import com.aether.home.core.power.PowerProfiles
import com.aether.home.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicLong

data class SystemStatus(val batteryPercent: Int? = null, val charging: Boolean = false, val powerSaveMode: Boolean = false)

/** Akku, Ladezustand, System-Energiesparmodus und RAM. */
class SystemStatusMonitor(private val context: Context, scope: CoroutineScope) {

    private val powerManager: PowerManager = context.getSystemService(PowerManager::class.java)

    val status: StateFlow<SystemStatus> = callbackFlow {
        var lastBattery: Intent? = null
        fun read(): SystemStatus {
            val level = lastBattery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = lastBattery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val plugged = (lastBattery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            return SystemStatus(
                batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
                charging = plugged,
                powerSaveMode = powerManager.isPowerSaveMode,
            )
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BATTERY_CHANGED) lastBattery = intent
                trySend(read())
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        lastBattery = ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        trySend(read())
        awaitClose { context.unregisterReceiver(receiver) }
    }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), SystemStatus())

    /** @return (verfügbarer RAM, Gesamt-RAM) in Bytes. */
    fun memorySnapshot(): Pair<Long, Long> {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return info.availMem to info.totalMem
    }
}

/** Führt Nutzerwahl + Gerätezustand zum aktiven [PowerProfile] zusammen. */
class PowerModeController(settings: SettingsRepository, systemStatus: SystemStatusMonitor, scope: CoroutineScope) {
    val profile: StateFlow<PowerProfile> = combine(
        settings.settings.map { it.powerChoice }.distinctUntilChanged(),
        systemStatus.status,
    ) { choice, st ->
        PowerProfiles.of(PowerPolicy.resolve(choice, st.batteryPercent, st.charging, st.powerSaveMode))
    }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), PowerProfiles.of(PowerMode.BALANCED))
}

/**
 * Inaktivitäts-Erkennung für den Bildschirmschoner.
 * Berührungen/Tasten melden sich über [onUserActivity] (siehe MainActivity.dispatchTouchEvent).
 * Dialoge, Kalibrierung oder laufende Spracheingabe "halten" das Display wach ([hold]/[release]).
 */
class IdleController {
    private val lastActivity = AtomicLong(SystemClock.elapsedRealtime())
    private val holds = MutableStateFlow<Set<String>>(emptySet())
    private val _isIdle = MutableStateFlow(false)
    val isIdle: StateFlow<Boolean> = _isIdle.asStateFlow()

    /** Nutzer-Einstellung „Bildschirmschoner nach X Minuten“ (null = wie Energieprofil). */
    @Volatile var overrideTimeoutMs: Long? = null

    fun onUserActivity() {
        lastActivity.set(SystemClock.elapsedRealtime())
        if (_isIdle.value) _isIdle.value = false
    }

    fun showScreensaverNow() {
        _isIdle.value = true
    }

    fun hold(reason: String) {
        holds.update { it + reason }
        onUserActivity()
    }

    fun release(reason: String) {
        holds.update { it - reason }
        lastActivity.set(SystemClock.elapsedRealtime())
    }

    suspend fun watch(profile: StateFlow<PowerProfile>) {
        while (currentCoroutineContext().isActive) {
            val timeout = overrideTimeoutMs ?: profile.value.idleTimeoutMs
            val elapsed = SystemClock.elapsedRealtime() - lastActivity.get()
            if (!_isIdle.value && holds.value.isEmpty() && elapsed >= timeout) _isIdle.value = true
            // Günstig: höchstens alle 5 s prüfen, kein Frame-Ticker.
            delay((timeout - elapsed).coerceIn(500L, 5_000L))
        }
    }
}
