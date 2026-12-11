package com.aether.home.presence

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.aether.home.core.presence.PresenceTracker
import com.aether.home.system.AppLauncher
import com.aether.home.system.IdleController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Einstellungen der Anwesenheitserkennung (kommen aus dem App-Starter-Konnektor). */
data class PresenceConfig(
    val enabled: Boolean = false,
    val absenceMinutes: Int = 5,
    val closeTemporaryViews: Boolean = true,
    val sleepMode: Boolean = true,
    val frontCamera: Boolean = true,
    /** Nur bei erkannter Person anwesend (lokales Modell); Bewegung allein weckt dann nicht mehr. */
    val personDetection: Boolean = false,
)

data class PresenceUi(
    val running: Boolean = false,
    val present: Boolean = true,
    val sleeping: Boolean = false,
    val lastMotionAgoSec: Long = 0,
    val error: String? = null,
    /** Letzte Personenprüfung: true/false, null = unsicher oder noch keine. */
    val personSeen: Boolean? = null,
)

/**
 * Steuert die Anwesenheitserkennung und reagiert auf „niemand mehr im Raum“:
 *   1. gestartete Apps (temporäre Ansichten) minimieren -> Dashboard nach vorne
 *   2. Bildschirmschoner starten
 *   3. optional Ruhemodus: Display stark abdunkeln und Bildschirm-an-Sperre lösen
 * Kommt jemand zurück (Bewegung oder Berührung), wird der Ruhemodus beendet.
 */
class PresenceController(
    private val context: Context,
    private val idle: IdleController,
    private val launcher: AppLauncher,
    val personDetector: PersonDetector? = null,
    private val scope: kotlinx.coroutines.CoroutineScope? = null,
) {
    private var lastPersonCheckMs = 0L
    private val _ui = MutableStateFlow(PresenceUi())
    val ui: StateFlow<PresenceUi> = _ui.asStateFlow()

    @Volatile var config = PresenceConfig()
        private set

    /** Wird vom Dienst je Messung aufgerufen; Intervall richtet sich nach dem Energiemodus. */
    @Volatile var analysisIntervalMs: Long = 1_000

    /** Privatsphäre-Modus: Kamera bleibt aus, egal was eingestellt ist. */
    @Volatile var privacy = false
        private set

    private val _arrivals = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Jemand ist (wieder) da bzw. bewegt sich – höchstens einmal pro Minute (Morgen-Briefing). */
    val arrivals: kotlinx.coroutines.flow.SharedFlow<Unit> = _arrivals
    private var lastArrivalSignal = 0L

    /** Niemand im Raum: Kamera seltener prüfen (spart Akku/Wärme), ein Schritt reicht zum Aufwachen. */
    val effectiveIntervalMs: Long get() = if (_ui.value.present) analysisIntervalMs else (analysisIntervalMs * 3).coerceAtMost(4_000)

    private var tracker = PresenceTracker(config.absenceMinutes * 60_000L, startPresentAtMs = now())

    fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun applyConfig(newConfig: PresenceConfig) {
        val old = config
        config = newConfig
        tracker.absenceTimeoutMs = newConfig.absenceMinutes * 60_000L
        applyPersonMode()
        if (newConfig.enabled && !old.enabled || newConfig.enabled && newConfig.frontCamera != old.frontCamera) start()
        if (!newConfig.enabled && old.enabled) stop()
    }

    fun setPrivacy(on: Boolean) {
        if (privacy == on) return
        privacy = on
        if (on) stop() else if (config.enabled) start()
    }

    fun start() {
        if (!config.enabled || privacy) return
        if (!hasCameraPermission()) {
            _ui.update { it.copy(running = false, error = "Kamera-Freigabe fehlt (Einstellungen → Berechtigungen)") }
            return
        }
        tracker = PresenceTracker(config.absenceMinutes * 60_000L, startPresentAtMs = now())
        applyPersonMode()
        runCatching { ContextCompat.startForegroundService(context, Intent(context, PresenceService::class.java)) }
            .onFailure { e -> _ui.update { it.copy(running = false, error = "Konnte Kamera-Erkennung nicht starten: ${e.message}") } }
    }

    /**
     * Gibt die Kamera kurz frei (z. B. für „Was siehst du?“) und startet die Anwesenheitserkennung danach wieder.
     * Die meisten Handys können nicht zwei Kameras gleichzeitig öffnen.
     */
    suspend fun <T> withCameraReleased(block: suspend () -> T): T {
        val wasRunning = _ui.value.running
        try {
            if (wasRunning) {
                context.stopService(Intent(context, PresenceService::class.java))
                kotlinx.coroutines.delay(400)
            }
            return block()
        } finally {
            if (wasRunning && config.enabled) start()
        }
    }

    fun stop() {
        context.stopService(Intent(context, PresenceService::class.java))
        onServiceStopped()
        wake()
    }

    /** Personenmodus nur, wenn eingeschaltet UND Modell vorhanden; sonst wird das Modell im Hintergrund geladen. */
    private fun applyPersonMode() {
        val detector = personDetector
        val want = config.personDetection && config.enabled && detector != null
        tracker.requirePerson = want && detector?.ready == true
        if (want && detector?.ready == false) {
            scope?.launch {
                val err = detector.ensureModel()
                if (err != null) _ui.update { it.copy(error = err) } else tracker.requirePerson = config.personDetection && config.enabled
            }
        }
        if (!want) detector?.close()
    }

    /** Vom Dienst je Messung gefragt: jetzt ein Einzelbild auf Personen prüfen? */
    internal fun wantsPersonCheck(): Boolean = tracker.wantsPersonCheck(now(), lastPersonCheckMs)

    internal fun onPersonCheck(found: Boolean?) {
        val t = now()
        lastPersonCheckMs = t
        when (tracker.onPersonCheck(found, t)) {
            PresenceTracker.Event.BECAME_PRESENT -> onPresent()
            else -> Unit
        }
        _ui.update { it.copy(personSeen = found, present = tracker.state == PresenceTracker.State.PRESENT) }
    }

    internal fun onServiceRunning() = _ui.update { it.copy(running = true, error = null) }

    internal fun onServiceStopped() = _ui.update { it.copy(running = false) }

    internal fun onServiceError(message: String) = _ui.update { it.copy(running = false, error = message) }

    internal fun onMotion(score: Float) {
        val t = now()
        val motionBefore = tracker.lastMotionAtMs
        when (tracker.onMeasurement(score, t)) {
            PresenceTracker.Event.BECAME_ABSENT -> onAbsent()
            PresenceTracker.Event.BECAME_PRESENT -> onPresent()
            null -> Unit
        }
        _ui.update { it.copy(present = tracker.state == PresenceTracker.State.PRESENT, lastMotionAgoSec = (t - tracker.lastMotionAtMs) / 1000) }
        if (tracker.lastMotionAtMs != motionBefore) signalArrival(t)
    }

    /** Berührungen zählen auch als Anwesenheit. */
    fun onUserActivity() {
        if (tracker.onUserActivity(now()) == PresenceTracker.Event.BECAME_PRESENT) onPresent()
        if (_ui.value.sleeping) wake()
    }

    /** Sofort in den Ruhemodus (auch per Sprachbefehl „gute Nacht“). */
    fun sleepNow() {
        idle.showScreensaverNow()
        _ui.update { it.copy(sleeping = true) }
    }

    fun wake() = _ui.update { it.copy(sleeping = false) }

    private fun onAbsent() {
        if (config.closeTemporaryViews && launcher.temporaryApps.value.isNotEmpty()) launcher.returnToDashboard()
        idle.showScreensaverNow()
        if (config.sleepMode) _ui.update { it.copy(sleeping = true) }
        _ui.update { it.copy(present = false) }
    }

    private fun signalArrival(t: Long) {
        if (t - lastArrivalSignal < 60_000) return
        lastArrivalSignal = t
        _arrivals.tryEmit(Unit)
    }

    private fun onPresent() {
        signalArrival(now())
        _ui.update { it.copy(present = true, sleeping = false) }
        idle.onUserActivity()
    }

    private fun now() = SystemClock.elapsedRealtime()
}
