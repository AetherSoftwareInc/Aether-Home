package com.aether.home.household

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.util.Log
import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Wie der Wecker klingelt. Lokal gespeichert (SharedPreferences), bleibt bei Updates erhalten. */
data class AlarmSettings(
    /** Sanft: leise anfangen und langsam lauter werden. Aus = klassischer Weckton in voller Lautstärke. */
    val gentle: Boolean = true,
    /** "ringtone" oder "spotify". */
    val source: String = SOURCE_RINGTONE,
    /** Gewählter Ton (content://…), leer = Standard-Weckton des Handys. */
    val toneUri: String = "",
    val toneName: String = "",
    /** Was auf Spotify laufen soll, z. B. „Dein Mix der Woche“. */
    val spotifyPlaylist: String = "",
    /** Wie lange es dauert, bis die Höchstlautstärke erreicht ist. */
    val fadeMinutes: Int = 3,
    /** Höchstlautstärke in Prozent der Gerätelautstärke. */
    val maxVolume: Int = 50,
    /** Taschenlampe blinkt beim Klingeln. */
    val flash: Boolean = false,
    /** Nach dem Ausschalten: Wetter und Termine ansagen. */
    val briefing: Boolean = true,
    /** Wie lange höchstens geklingelt wird, bevor der Wecker von selbst aufhört. */
    val maxRingMinutes: Int = 15,
) {
    companion object {
        const val SOURCE_RINGTONE = "ringtone"
        const val SOURCE_SPOTIFY = "spotify"
    }
}

class AlarmSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("aether_alarm", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AlarmSettings> = _state.asStateFlow()

    private fun read(): AlarmSettings {
        val d = AlarmSettings()
        return AlarmSettings(
            gentle = prefs.getBoolean("gentle", d.gentle),
            source = prefs.getString("source", d.source) ?: d.source,
            toneUri = prefs.getString("tone_uri", d.toneUri) ?: "",
            toneName = prefs.getString("tone_name", d.toneName) ?: "",
            spotifyPlaylist = prefs.getString("spotify", d.spotifyPlaylist) ?: "",
            fadeMinutes = prefs.getInt("fade", d.fadeMinutes).coerceIn(0, 15),
            maxVolume = prefs.getInt("max_volume", d.maxVolume).coerceIn(5, 100),
            flash = prefs.getBoolean("flash", d.flash),
            briefing = prefs.getBoolean("briefing", d.briefing),
            maxRingMinutes = prefs.getInt("max_ring", d.maxRingMinutes).coerceIn(1, 60),
        )
    }

    fun update(block: (AlarmSettings) -> AlarmSettings) {
        val s = block(_state.value)
        prefs.edit()
            .putBoolean("gentle", s.gentle).putString("source", s.source)
            .putString("tone_uri", s.toneUri).putString("tone_name", s.toneName)
            .putString("spotify", s.spotifyPlaylist).putInt("fade", s.fadeMinutes)
            .putInt("max_volume", s.maxVolume).putBoolean("flash", s.flash)
            .putBoolean("briefing", s.briefing).putInt("max_ring", s.maxRingMinutes)
            .apply()
        _state.value = s
    }
}

/**
 * Spielt den Wecker selbst ab (statt über die Benachrichtigung): fängt sehr leise an, wird über
 * [AlarmSettings.fadeMinutes] langsam lauter bis zur Höchstlautstärke, optional mit Spotify-Playlist
 * und blinkender Taschenlampe. Die ursprüngliche Lautstärke wird danach wiederhergestellt.
 */
class GentleAlarm(
    private val context: Context,
    val store: AlarmSettingsStore,
    private val scope: CoroutineScope,
    /** Startet eine Playlist auf Spotify; liefert true bei Erfolg. */
    private val playSpotify: suspend (String) -> Boolean,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var player: MediaPlayer? = null
    private var job: Job? = null
    private var flashJob: Job? = null
    private var restore: Pair<Int, Int>? = null // Stream to alte Lautstärke
    private var spotifyActive = false

    val ringing: Boolean get() = job?.isActive == true

    /** Während Aether zuhört oder spricht: Weckton fast stumm, damit „Computer, noch 10 Minuten“ ankommt. */
    @Volatile var ducked = false

    /** Startet das Klingeln. [previewSeconds] > 0 = Probehören (kurz, mit schnellem Lauterwerden). */
    fun start(previewSeconds: Int = 0, onTimeout: () -> Unit = {}) {
        stop()
        val s = store.state.value
        val preview = previewSeconds > 0
        job = scope.launch {
            val fadeMs = if (preview) previewSeconds * 1000L else if (s.gentle) s.fadeMinutes * 60_000L else 0L
            val useSpotify = s.source == AlarmSettings.SOURCE_SPOTIFY && s.spotifyPlaylist.isNotBlank()
            var stream = AudioManager.STREAM_ALARM
            if (useSpotify) {
                stream = AudioManager.STREAM_MUSIC
                rememberVolume(stream)
                setVolumeFraction(stream, 0.02f)
                spotifyActive = runCatching { playSpotify(s.spotifyPlaylist) }.getOrDefault(false)
                if (!spotifyActive) {
                    Log.w(TAG, "Spotify-Wecker ging nicht, nehme den Weckton")
                    restoreVolume()
                    stream = AudioManager.STREAM_ALARM
                }
            }
            if (!spotifyActive) {
                rememberVolume(stream)
                setVolumeFraction(stream, s.maxVolume / 100f)
                if (!startTone(s.toneUri)) { Log.w(TAG, "Kein Weckton abspielbar"); return@launch }
            }
            if (s.flash && !preview) startFlash()
            val target = s.maxVolume / 100f
            val start = System.currentTimeMillis()
            val endAt = start + if (preview) previewSeconds * 1000L else s.maxRingMinutes * 60_000L
            while (isActive && System.currentTimeMillis() < endAt) {
                val t = if (fadeMs <= 0) 1f else ((System.currentTimeMillis() - start).toFloat() / fadeMs).coerceIn(0f, 1f)
                if (spotifyActive) {
                    // Stufen sind schon dB-Schritte: linear über die Zeit, sonst bleibt es lange leise und springt am Ende.
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    val idx = if (ducked) 1 else com.aether.home.core.media.VolumeMath.rampIndex(t, max, target)
                    runCatching { if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) != idx) audio.setStreamVolume(AudioManager.STREAM_MUSIC, idx, 0) }
                } else {
                    // Player-Gain ist ein linearer Faktor: von ca. -36 dB exponentiell hoch auf 0 dB.
                    val curve = com.aether.home.core.media.VolumeMath.rampGain(t)
                    val v = if (ducked) curve * 0.1f else curve
                    runCatching { player?.setVolume(v, v) }
                }
                delay(if (spotifyActive) 1_000 else 150)
            }
            if (isActive) { stop(); if (!preview) onTimeout() }
        }
    }

    fun stop() {
        job?.cancel(); job = null
        flashJob?.cancel(); flashJob = null
        torch(false)
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        if (spotifyActive) {
            runCatching {
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
            }
            spotifyActive = false
        }
        restoreVolume()
    }

    private fun startTone(uri: String): Boolean {
        val candidates = listOfNotNull(
            uri.takeIf { it.isNotBlank() }?.let(Uri::parse),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
        )
        for (u in candidates) {
            val p = MediaPlayer()
            val ok = runCatching {
                p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                p.setDataSource(context, u)
                p.isLooping = true
                p.prepare()
                p.setVolume(0.016f, 0.016f)
                p.start()
            }.isSuccess
            if (ok) { player = p; return true }
            p.release()
        }
        return false
    }

    private fun rememberVolume(stream: Int) {
        if (restore == null) restore = stream to audio.getStreamVolume(stream)
    }

    private fun restoreVolume() {
        restore?.let { (stream, v) -> runCatching { audio.setStreamVolume(stream, v, 0) } }
        restore = null
    }

    private fun setVolumeFraction(stream: Int, f: Float) {
        val max = audio.getStreamMaxVolume(stream)
        val idx = com.aether.home.core.media.VolumeMath.percentToIndex((f * 100).roundToInt(), max).coerceAtLeast(1)
        runCatching { if (audio.getStreamVolume(stream) != idx) audio.setStreamVolume(stream, idx, 0) }
    }

    // ── Taschenlampe ──
    private val cameras = context.getSystemService(CameraManager::class.java)
    private val torchId: String? by lazy {
        runCatching {
            cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        }.getOrNull()
    }

    private fun torch(on: Boolean) {
        val id = torchId ?: return
        runCatching { cameras.setTorchMode(id, on) }
    }

    private fun startFlash() {
        flashJob = scope.launch {
            while (isActive) { torch(true); delay(250); torch(false); delay(750) }
        }
    }

    private companion object { const val TAG = "AetherAlarm" }
}
