package com.aether.home.voice.wakeword

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.aether.home.AetherApp
import com.aether.home.MainActivity
import com.aether.home.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Dauer-Wake-Word: hält das Hören auf „Aether“ auch dann am Laufen, wenn eine andere App im
 * Vordergrund ist. Android verlangt dafür eine sichtbare Benachrichtigung (Mikrofon-Symbol) –
 * so ist jederzeit erkennbar, dass Aether zuhört. Audio wird nur lokal ausgewertet.
 *
 * Android erlaubt den Start nur, während Aether sichtbar ist (MainActivity.onStart).
 */
class ListeningService : LifecycleService() {

    private val container get() = (application as AetherApp).container
    private var job: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            lifecycleScope.launch { container.settings.setWakeWordBackground(false) }
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive != true) job = lifecycleScope.launch { container.wakeWord.run() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }

    private fun notification(): android.app.Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Wake-Word im Hintergrund", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Zeigt an, dass Aether auf das Aktivierungswort hört."
                    setShowBadge(false)
                },
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ListeningService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Aether hört auf „Aether“")
            .setContentText("Erkennung läuft lokal auf dem Gerät.")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Ausschalten", stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "aether_listening"
        private const val NOTIFICATION_ID = 4711
        private const val ACTION_STOP = "com.aether.home.wake.STOP"

        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, ListeningService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ListeningService::class.java))
        }
    }
}
