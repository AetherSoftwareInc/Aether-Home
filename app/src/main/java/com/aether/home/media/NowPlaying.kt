package com.aether.home.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Was gerade in irgendeiner App läuft (Spotify, YouTube Music, Podcasts … oder Aethers Radio). */
data class NowPlaying(
    val title: String,
    val artist: String?,
    val app: String,
    val packageName: String,
    val art: Bitmap?,
    val playing: Boolean,
    val durationMs: Long = 0,
)

/**
 * Nur nötig, damit Android Aether die laufenden Mediensitzungen anderer Apps zeigt.
 * Aether liest damit KEINE Benachrichtigungsinhalte aus – der Dienst bleibt leer.
 */
class MediaListenerService : NotificationListenerService()

/**
 * Beobachtet die aktive Mediensitzung (braucht die Freigabe „Benachrichtigungszugriff“).
 * Ohne Freigabe zeigt die Karte nur Aethers eigenes Radio.
 */
class NowPlayingRepository(private val context: Context) {

    private val msm = context.getSystemService(MediaSessionManager::class.java)
    private val component = ComponentName(context, MediaListenerService::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var current: MediaController? = null
    private var listening = false

    private val _state = MutableStateFlow<NowPlaying?>(null)
    val state: StateFlow<NowPlaying?> = _state.asStateFlow()

    fun hasAccess(): Boolean = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun accessSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onSessionDestroyed() { pickSession(null) }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers -> pickSession(controllers) }

    /** Startet die Beobachtung, sobald die Freigabe da ist (mehrfach aufrufbar, z. B. in onResume). */
    fun refresh() {
        if (!hasAccess()) { stop(); return }
        if (!listening) {
            runCatching { msm.addOnActiveSessionsChangedListener(sessionsListener, component, main) }.onSuccess { listening = true }
        }
        pickSession(null)
    }

    private fun stop() {
        if (listening) runCatching { msm.removeOnActiveSessionsChangedListener(sessionsListener) }
        listening = false
        current?.unregisterCallback(callback)
        current = null
        _state.value = null
    }

    private fun pickSession(list: List<MediaController>?) {
        val sessions = list ?: runCatching { msm.getActiveSessions(component) }.getOrDefault(emptyList())
        // Bevorzugt die Sitzung, die gerade spielt; sonst die oberste.
        val best = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
        if (best?.sessionToken != current?.sessionToken) {
            current?.unregisterCallback(callback)
            current = best
            best?.registerCallback(callback, main)
        }
        publish()
    }

    private fun publish() {
        val c = current
        val m = c?.metadata
        if (c == null || m == null) { _state.value = null; return }
        val title = m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        if (title.isNullOrBlank()) { _state.value = null; return }
        val appLabel = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(c.packageName, 0)).toString()
        }.getOrDefault(c.packageName)
        _state.value = NowPlaying(
            title = title,
            artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            app = if (c.packageName == context.packageName) "Aether Radio" else appLabel,
            packageName = c.packageName,
            art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
            playing = c.playbackState?.state == PlaybackState.STATE_PLAYING,
            durationMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION),
        )
    }

    /** Aktuelle Wiedergabeposition (ms), hochgerechnet seit der letzten Meldung der App; -1 = unbekannt. */
    fun positionMs(): Long {
        val st = current?.playbackState ?: return -1
        if (st.position < 0) return -1
        if (st.state != PlaybackState.STATE_PLAYING) return st.position
        val elapsed = android.os.SystemClock.elapsedRealtime() - st.lastPositionUpdateTime
        return st.position + (elapsed * st.playbackSpeed).toLong()
    }

    fun playPause() {
        val c = current ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() { current?.transportControls?.skipToNext() }
    fun previous() { current?.transportControls?.skipToPrevious() }

    /** Öffnet die App, aus der die Musik kommt. */
    fun openApp() {
        val c = current ?: return
        c.sessionActivity?.let { runCatching { it.send() }; return }
        context.packageManager.getLaunchIntentForPackage(c.packageName)?.let {
            runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
