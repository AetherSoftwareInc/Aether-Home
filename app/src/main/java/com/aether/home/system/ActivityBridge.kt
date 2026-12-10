package com.aether.home.system

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import com.aether.home.MainActivity
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/** Ereignisse, die die UI ausführen soll (z. B. „temporäre Ansichten schließen“). */
enum class UiEvent { GO_HOME, OPEN_STORE, OPEN_CAMERA, OPEN_GALLERY, OPEN_LYRICS, OPEN_DROP }

/**
 * Verbindung zwischen App-Logik und der (einzigen) Activity: Bild-im-Bild, Zurück-zum-Dashboard,
 * UI-Ereignisse. Hält die Activity nur schwach, damit nichts „leakt“.
 */
class ActivityBridge(private val appContext: Context) {

    private var ref: WeakReference<ComponentActivity>? = null

    private val _inPip = MutableStateFlow(false)
    /** true, solange Aether als Mini-Dashboard (Bild-im-Bild) über einer anderen App schwebt. */
    val inPip: StateFlow<Boolean> = _inPip.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val activity: ComponentActivity? get() = ref?.get()

    /** true, solange Aether sichtbar ist (zwischen onStart und onStop). */
    @Volatile var visible: Boolean = false

    fun attach(activity: ComponentActivity) {
        ref = WeakReference(activity)
    }

    fun detach(activity: ComponentActivity) {
        if (ref?.get() === activity) ref = null
    }

    fun onPipChanged(inPip: Boolean) {
        _inPip.value = inPip
    }

    fun emit(event: UiEvent) {
        _events.tryEmit(event)
    }

    /** Wechselt in das Mini-Dashboard. Nur möglich, solange Aether sichtbar ist. */
    fun enterPip(): Boolean {
        val a = activity ?: return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return runCatching {
            a.enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        }.getOrDefault(false)
    }

    /**
     * Holt das Dashboard nach vorne (gestartete Apps rutschen in den Hintergrund = „minimiert“)
     * und schließt eigene temporäre Ansichten. Aus dem Hintergrund erlaubt Android das nur mit
     * sichtbarem Bild-im-Bild-Fenster oder der Freigabe „Über anderen Apps einblenden“.
     */
    fun bringDashboardToFront() {
        emit(UiEvent.GO_HOME)
        runCatching {
            appContext.startActivity(
                Intent(appContext, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_RETURN_HOME, true),
            )
        }
    }
}
