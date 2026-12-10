package com.aether.home

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import android.os.Build
import com.aether.home.system.UiEvent
import com.aether.home.voice.wakeword.ListeningService
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.aether.home.ui.AetherRoot
import kotlinx.coroutines.launch

/**
 * Single-Activity-App: Onboarding, Command Center, Bildschirmschoner, Einstellungen und
 * alle künftigen Module laufen als Compose-Screens in DIESER Activity –
 * dadurch gilt der Landscape-Lock automatisch überall.
 */
class MainActivity : ComponentActivity() {

    private val container by lazy { (application as AetherApp).container }

    override fun onCreate(savedInstanceState: Bundle?) {
        // LANDSCAPE-LOCK Ebene 2: zusätzlich zur Manifest-Angabe zur Laufzeit erzwingen.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        hideSystemBars()
        container.bridge.attach(this)
        handleIntent(intent)

        setContent { AetherRoot(container) }

        // Alles Laufende (Idle-Timer, Content-Refresh, Wake-Word) nur im Vordergrund:
        // Beim Verlassen der App wird es gestoppt -> keine Hintergrundlast, kein Mithören im Hintergrund.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { container.runWhileForeground() }
        }
        // Dauer-Wake-Word: Dienst darf nur gestartet werden, während Aether sichtbar ist.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                container.settings.settings
                    .map { it.wakeWordEnabled && it.wakeWordBackground }
                    .distinctUntilChanged()
                    .collect { on ->
                        if (on && container.wakeWord.hasMicPermission()) ListeningService.start(this@MainActivity)
                        else ListeningService.stop(this@MainActivity)
                    }
            }
        }
        // Klingelt etwas: auch über dem Sperrbildschirm anzeigen und Bildschirm einschalten.
        lifecycleScope.launch {
            container.household.ringing.map { it.isNotEmpty() }.distinctUntilChanged().collect { ringing ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    setShowWhenLocked(ringing)
                    setTurnScreenOn(ringing)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        container.bridge.visible = true
    }

    override fun onStop() {
        container.bridge.visible = false
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** „Zurück zum Dashboard“ (z. B. bei Abwesenheit): temporäre Ansichten schließen. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_RETURN_HOME, false) == true) {
            intent.removeExtra(EXTRA_RETURN_HOME)
            container.bridge.emit(UiEvent.GO_HOME)
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        container.bridge.onPipChanged(isInPictureInPictureMode)
        if (!isInPictureInPictureMode) hideSystemBars()
    }

    override fun onDestroy() {
        container.bridge.detach(this)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        container.bridge.attach(this)
        if (container.presence.config.enabled && !container.presence.ui.value.running) container.presence.start()
        container.presence.onUserActivity()
        container.wakeWord.refreshPermission()
        container.voicePacks.refreshStates()
        container.nowPlaying.refresh()
        container.idle.onUserActivity()
    }

    /** Jede Berührung/Taste setzt den Inaktivitäts-Timer zurück (beendet auch den Bildschirmschoner). */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        container.idle.onUserActivity()
        container.presence.onUserActivity()
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        container.idle.onUserActivity()
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    companion object {
        const val EXTRA_RETURN_HOME = "com.aether.home.RETURN_HOME"
        /** Geöffnet aus einer Klingel-Benachrichtigung (die Klingel-Anzeige erscheint automatisch). */
        const val EXTRA_RINGING = "com.aether.home.RINGING"
    }

    /** Immersiver Modus: die App zeigt ihre eigene, minimale Statusleiste. */
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
