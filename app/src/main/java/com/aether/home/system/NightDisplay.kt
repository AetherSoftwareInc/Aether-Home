package com.aether.home.system

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.aether.home.AetherApp
import com.aether.home.MainActivity
import com.aether.home.core.display.NightDisplaySchedule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Display-Nachtmodus: abends Display aus (Geräte-Admin, `lockNow`), morgens wieder an
 * (Aether-Ansicht mit `setTurnScreenOn`/`setShowWhenLocked`, siehe [MainActivity]).
 * Klingelt ein Wecker, schaltet er das Display ohnehin ein.
 */
class NightDisplayController(private val context: Context, private val system: SystemAccess) {
    private val prefs = context.getSharedPreferences("aether_night_display", Context.MODE_PRIVATE)
    private val am = context.getSystemService(AlarmManager::class.java)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<NightDisplaySchedule> = _state.asStateFlow()

    private fun read() = NightDisplaySchedule(
        enabled = prefs.getBoolean("enabled", false),
        off = NightDisplaySchedule.parseTime(prefs.getString("off", "") ?: "") ?: LocalTime.of(22, 30),
        on = NightDisplaySchedule.parseTime(prefs.getString("on", "") ?: "") ?: LocalTime.of(6, 30),
    )

    fun update(block: (NightDisplaySchedule) -> NightDisplaySchedule) {
        val s = block(_state.value)
        prefs.edit().putBoolean("enabled", s.enabled)
            .putString("off", NightDisplaySchedule.format(s.off)).putString("on", NightDisplaySchedule.format(s.on)).apply()
        _state.value = s
        reschedule()
    }

    /** Ohne Geräte-Admin geht das Display nicht per App aus. */
    fun canTurnOff(): Boolean = system.isAdmin()

    fun reschedule() {
        am.cancel(intent(ACTION_OFF)); am.cancel(intent(ACTION_ON))
        val s = _state.value
        if (!s.enabled) return
        val now = LocalDateTime.now()
        exact(s.nextOff(now), intent(ACTION_OFF))
        exact(s.nextOn(now), intent(ACTION_ON))
    }

    private fun exact(at: LocalDateTime, op: PendingIntent) {
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val exactOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        runCatching {
            if (exactOk) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, op)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, op)
        }
    }

    private fun intent(action: String): PendingIntent = PendingIntent.getBroadcast(
        context, action.hashCode(), Intent(context, NightDisplayReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Display jetzt aus (Sprachbefehl oder Zeitplan). false = Geräte-Admin fehlt. */
    fun turnOffNow(): Boolean = system.lockScreen()

    /** Display einschalten und Aether zeigen; ohne PIN/Muster wird auch entsperrt. */
    fun turnOnNow() {
        // Zusätzlich kurz wecken: manche Geräte starten die Activity sonst bei dunklem Display.
        runCatching {
            @Suppress("DEPRECATION")
            val flags = android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP
            context.getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(flags, "aether:night-display-on").acquire(5_000)
        }
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra(MainActivity.EXTRA_WAKE_SCREEN, true),
            )
        }
    }

    fun isSecureLock(): Boolean = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    companion object {
        const val ACTION_OFF = "com.aether.home.NIGHT_DISPLAY_OFF"
        const val ACTION_ON = "com.aether.home.NIGHT_DISPLAY_ON"
    }
}

class NightDisplayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = (context.applicationContext as AetherApp).container
        when (intent.action) {
            // Nicht ausschalten, während ein Wecker/Timer klingelt.
            NightDisplayController.ACTION_OFF -> if (c.household.ringing.value.isEmpty()) c.nightDisplay.turnOffNow()
            NightDisplayController.ACTION_ON -> c.nightDisplay.turnOnNow()
        }
        c.nightDisplay.reschedule()
    }
}
