package com.aether.home.presence

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.aether.home.AetherApp
import com.aether.home.MainActivity
import com.aether.home.R
import com.aether.home.core.presence.MotionDetector
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Vordergrund-Dienst für die Anwesenheitserkennung. Android verlangt dafür eine sichtbare
 * Benachrichtigung („Aether erkennt Anwesenheit“) – so ist immer erkennbar, dass die Kamera aktiv ist.
 *
 * Datenschutz: Analysiert wird nur der Helligkeitskanal in ~320×240 Pixeln, ca. 1× pro Sekunde
 * (Energiesparmodus seltener). Es wird nichts gespeichert, aufgezeichnet oder gesendet.
 */
class PresenceService : LifecycleService() {

    private val controller get() = (application as AetherApp).container.presence
    private var analysisExecutor: ExecutorService? = null
    private val detector = MotionDetector()
    private var buffer = ByteArray(0)
    @Volatile private var lastAnalysisMs = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0,
            )
        } catch (e: Exception) {
            controller.onServiceError("Android erlaubt den Kamera-Dienst gerade nicht: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        startCamera()
        return START_NOT_STICKY
    }

    private fun startCamera() {
        val executor = analysisExecutor ?: Executors.newSingleThreadExecutor().also { analysisExecutor = it }
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(ResolutionStrategy(Size(320, 240), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                            .build(),
                    )
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { image ->
                    try {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastAnalysisMs >= controller.effectiveIntervalMs) {
                            lastAnalysisMs = now
                            val plane = image.planes[0]
                            val buf = plane.buffer
                            buf.rewind()
                            if (buffer.size != buf.remaining()) buffer = ByteArray(buf.remaining())
                            buf.get(buffer)
                            val score = detector.feed(buffer, image.width, image.height, plane.rowStride, plane.pixelStride)
                            controller.onMotion(score)
                            // Sparsam: nur nach Bewegung (wenn abwesend) bzw. selten bei Stillstand ein Einzelbild prüfen.
                            if (controller.wantsPersonCheck()) {
                                val found = controller.personDetector?.detect(
                                    buffer, image.width, image.height, plane.rowStride, plane.pixelStride, image.imageInfo.rotationDegrees,
                                )
                                controller.onPersonCheck(found)
                            }
                        }
                    } finally {
                        image.close()
                    }
                }
                val selector = if (controller.config.frontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, analysis)
                controller.onServiceRunning()
            } catch (e: Exception) {
                controller.onServiceError("Kamera nicht verfügbar: ${e.message}")
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onDestroy() {
        runCatching { ProcessCameraProvider.getInstance(this).get().unbindAll() }
        analysisExecutor?.shutdown()
        analysisExecutor = null
        detector.reset()
        controller.onServiceStopped()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Anwesenheitserkennung", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Zeigt an, dass die Kamera lokal auf Bewegung im Raum achtet"
                },
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_presence)
            .setContentTitle("Aether erkennt Anwesenheit")
            .setContentText("Nur lokal, ohne Aufnahme. Bei Abwesenheit geht das Dashboard in den Ruhemodus.")
            .setOngoing(true)
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val CHANNEL = "presence"
        private const val NOTIFICATION_ID = 41
    }
}
