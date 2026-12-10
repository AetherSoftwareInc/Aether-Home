package com.aether.home.household

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.aether.home.AetherApp
import com.aether.home.MainActivity
import com.aether.home.core.household.HouseAlarm
import com.aether.home.core.household.HouseReminder
import com.aether.home.core.household.HouseTimer
import com.aether.home.core.household.nextTrigger
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Plant Timer/Wecker/Erinnerungen über den AlarmManager.
 * - Wecker: setAlarmClock (höchste Zuverlässigkeit, Android zeigt das Wecker-Symbol in der Statusleiste).
 * - Timer & Erinnerungen: exakt und auch im Doze-Modus (setExactAndAllowWhileIdle).
 * Fehlt die Freigabe für exakte Alarme, wird ungefähr geplant (Android kann dann einige Minuten verschieben).
 */
class HouseholdScheduler(private val context: Context) {

    private val am = context.getSystemService(AlarmManager::class.java)

    fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()

    fun scheduleTimer(t: HouseTimer) = exact(KIND_TIMER, t.id, t.endsAtMs)
    fun scheduleReminder(r: HouseReminder) = exact(KIND_REMINDER, r.id, r.atMs)
    fun scheduleSnooze(id: String, atMs: Long) = exact(KIND_SNOOZE, id, atMs)

    fun scheduleAlarm(a: HouseAlarm) {
        val zone = ZoneId.systemDefault()
        val next = a.nextTrigger(LocalDateTime.now(), zone) ?: return cancel(KIND_ALARM, a.id)
        val at = next.atZone(zone).toInstant().toEpochMilli()
        val op = fireIntent(KIND_ALARM, a.id)
        if (canScheduleExact()) {
            val show = PendingIntent.getActivity(
                context, 9_001, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            runCatching { am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), op) }
                .onFailure { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, op) }
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, op)
        }
    }

    private fun exact(kind: String, id: String, atMs: Long) {
        val op = fireIntent(kind, id)
        val at = atMs.coerceAtLeast(System.currentTimeMillis() + 500)
        if (canScheduleExact()) {
            runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, op) }
                .onFailure { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, op) }
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, op)
        }
    }

    fun cancel(kind: String, id: String) {
        am.cancel(fireIntent(kind, id))
    }

    private fun fireIntent(kind: String, id: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        (kind + id).hashCode(),
        Intent(context, HouseholdReceiver::class.java).setAction(ACTION_FIRE).putExtra(EXTRA_KIND, kind).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val KIND_TIMER = "timer"
        const val KIND_ALARM = "alarm"
        const val KIND_REMINDER = "reminder"
        const val KIND_SNOOZE = "snooze"
        const val ACTION_FIRE = "com.aether.home.household.FIRE"
        const val ACTION_STOP = "com.aether.home.household.STOP"
        const val ACTION_SNOOZE = "com.aether.home.household.SNOOZE"
        const val EXTRA_KIND = "kind"
        const val EXTRA_ID = "id"
    }
}

/** Empfängt geplante Zeitpunkte sowie „Stopp“/„Schlummern“ aus der Benachrichtigung. */
class HouseholdReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val repo = (context.applicationContext as AetherApp).container.household
        val id = intent.getStringExtra(HouseholdScheduler.EXTRA_ID)
        when (intent.action) {
            HouseholdScheduler.ACTION_FIRE -> {
                val kind = intent.getStringExtra(HouseholdScheduler.EXTRA_KIND) ?: return
                repo.onFired(kind, id ?: return)
            }
            HouseholdScheduler.ACTION_STOP -> repo.stopRinging(id)
            HouseholdScheduler.ACTION_SNOOZE -> repo.snooze(9, id)
        }
    }
}
