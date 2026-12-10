package com.aether.home.household

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.aether.home.MainActivity
import com.aether.home.R

/**
 * Klingel-Benachrichtigungen: Wecker-Ton in Schleife (FLAG_INSISTENT) über den Wecker-Audiokanal,
 * Vollbild-Hinweis bei gesperrtem Bildschirm, Knöpfe „Stopp“ und „Schlummern“. Endet nach 10 Minuten von selbst.
 */
object HouseholdNotifications {
    private const val CHANNEL_RING = "aether_ring_v1"
    /** Für den sanften Wecker: Aether spielt den Ton selbst, die Benachrichtigung bleibt stumm. */
    private const val CHANNEL_QUIET = "aether_alarm_quiet_v1"
    private const val TIMEOUT_MS = 10 * 60_000L

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_QUIET) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_QUIET, "Sanfter Wecker", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Wecker, der leise anfängt. Der Ton kommt von Aether selbst."
                    setSound(null, null)
                    enableVibration(false)
                    setBypassDnd(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
            )
        }
        if (nm.getNotificationChannel(CHANNEL_RING) != null) return
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RING, "Timer, Wecker & Erinnerungen", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Klingelt, wenn ein Timer abläuft, der Wecker klingelt oder eine Erinnerung fällig ist."
                setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 400, 600)
                setBypassDnd(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    fun canPost(context: Context): Boolean =
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun showRinging(context: Context, r: Ringing, silent: Boolean = false) {
        ensureChannel(context)
        if (!canPost(context)) return // In der App erscheint trotzdem die Klingel-Anzeige.
        val open = PendingIntent.getActivity(
            context, r.id.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_RINGING, r.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun action(action: String, req: Int) = PendingIntent.getBroadcast(
            context, r.id.hashCode() + req,
            Intent(context, HouseholdReceiver::class.java).setAction(action).putExtra(HouseholdScheduler.EXTRA_ID, r.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(context, if (silent) CHANNEL_QUIET else CHANNEL_RING)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(r.title)
            .setContentText(r.text)
            .setCategory(if (r.kind == RingKind.REMINDER) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .setDeleteIntent(action(HouseholdScheduler.ACTION_STOP, 3))
            .setAutoCancel(true)
            .setOngoing(r.kind != RingKind.REMINDER)
            .setTimeoutAfter(TIMEOUT_MS)
            .addAction(0, "Stopp", action(HouseholdScheduler.ACTION_STOP, 1))
        if (r.kind != RingKind.REMINDER) builder.addAction(0, "Schlummern (9 Min.)", action(HouseholdScheduler.ACTION_SNOOZE, 2))
        val n = builder.build()
        if (r.kind != RingKind.REMINDER && !silent) n.flags = n.flags or Notification.FLAG_INSISTENT
        runCatching { NotificationManagerCompat.from(context).notify(r.id.hashCode(), n) }
    }

    fun cancel(context: Context, id: String) {
        NotificationManagerCompat.from(context).cancel(id.hashCode())
    }
}
