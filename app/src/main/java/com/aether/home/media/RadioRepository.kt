package com.aether.home.media

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.aether.home.core.media.RadioBrowser
import com.aether.home.core.media.RadioStation
import com.aether.home.core.media.StationMatcher
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.coroutines.resume

data class RadioUi(
    val station: RadioStation? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    /** Aktueller Titel aus dem Stream („Künstler – Titel“), sofern der Sender ihn mitsendet. */
    val streamTitle: String? = null,
    val error: String? = null,
)

@Serializable
private data class RadioStore(val favorites: List<RadioStation> = emptyList(), val last: RadioStation? = null)

/**
 * Internetradio: Sendersuche über radio-browser.info (frei, ohne Konto), Favoriten und letzter Sender
 * lokal in files/radio.json, Wiedergabe im [RadioService].
 */
class RadioRepository(
    private val context: Context,
    private val http: HttpClient,
    private val connectivity: ConnectivityMonitor,
    private val scope: CoroutineScope,
) {
    private val file = File(context.filesDir, "radio.json")
    private val json = Json { ignoreUnknownKeys = true }
    private var controller: MediaController? = null
    private var ducked = false

    private val _ui = MutableStateFlow(RadioUi())
    val ui: StateFlow<RadioUi> = _ui.asStateFlow()

    private val _favorites = MutableStateFlow<List<RadioStation>>(emptyList())
    val favorites: StateFlow<List<RadioStation>> = _favorites.asStateFlow()

    private var last: RadioStation? = null

    init {
        runCatching { json.decodeFromString<RadioStore>(file.readText()) }.getOrNull()?.let {
            _favorites.value = it.favorites
            last = it.last
            _ui.update { u -> u.copy(station = it.last) }
        }
    }

    val lastStation: RadioStation? get() = last

    private fun persist() {
        val data = RadioStore(_favorites.value, last)
        scope.launch(Dispatchers.IO) { runCatching { file.writeText(json.encodeToString(data)) } }
    }

    // ── Suche ──

    private suspend fun query(path: String): List<RadioStation>? {
        for (server in RadioBrowser.servers) {
            val r = http.getText("https://$server$path", timeoutMs = 8_000)
            if (r is NetResult.Ok) return RadioBrowser.parse(r.value)
        }
        return null
    }

    /** null = keine Verbindung zur Radio-Datenbank. */
    suspend fun search(name: String): List<RadioStation>? = query(RadioBrowser.searchPath(name))

    suspend fun popular(country: String = "DE"): List<RadioStation>? = query(RadioBrowser.topPath(country))

    /** Sucht den passendsten Sender und spielt ihn. Gibt ihn zurück (null = nichts gefunden / offline). */
    suspend fun playByName(name: String): RadioStation? {
        _favorites.value.firstOrNull { it.name.equals(name, true) }?.let { play(it); return it }
        val found = search(name) ?: return null
        val best = StationMatcher.best(name, found) ?: return null
        play(best)
        return best
    }

    // ── Wiedergabe ──

    private suspend fun controller(): MediaController = withContext(Dispatchers.Main) {
        controller?.takeIf { it.isConnected }?.let { return@withContext it }
        val token = SessionToken(context, ComponentName(context, RadioService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        val c = suspendCancellableCoroutine { cont ->
            future.addListener({ runCatching { future.get() }.onSuccess { cont.resume(it) }.onFailure { cont.cancel(it) } }, ContextCompat.getMainExecutor(context))
            cont.invokeOnCancellation { MediaController.releaseFuture(future) }
        }
        c.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = _ui.update { it.copy(playing = isPlaying, error = if (isPlaying) null else it.error) }
            override fun onPlaybackStateChanged(state: Int) = _ui.update { it.copy(buffering = state == Player.STATE_BUFFERING) }
            override fun onMediaMetadataChanged(m: MediaMetadata) {
                // ICY-Metadaten des Streams („Künstler - Titel“)
                val t = m.title?.toString()?.takeIf { it.isNotBlank() && it != _ui.value.station?.name }
                _ui.update { it.copy(streamTitle = t ?: it.streamTitle) }
            }
            override fun onPlayerError(error: PlaybackException) = _ui.update {
                it.copy(playing = false, buffering = false, error = "Sender nicht erreichbar (${error.errorCodeName})")
            }
        })
        controller = c
        c
    }

    suspend fun play(station: RadioStation) {
        if (!connectivity.currentlyOnline()) {
            _ui.update { it.copy(station = station, error = "Keine Internetverbindung") }
            return
        }
        last = station
        persist()
        _ui.update { RadioUi(station = station, buffering = true) }
        val c = controller()
        withContext(Dispatchers.Main) {
            val item = MediaItem.Builder()
                .setMediaId(station.id)
                .setUri(station.url)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(station.name)
                        .setStation(station.name)
                        .setArtworkUri(station.favicon.takeIf { it.startsWith("https://") }?.let(Uri::parse))
                        .build(),
                )
                .build()
            c.setMediaItem(item)
            c.prepare()
            c.volume = if (ducked) DUCK_VOLUME else 1f
            c.play()
        }
    }

    /** Letzten Sender fortsetzen. false = es gibt noch keinen. */
    suspend fun resume(): Boolean {
        val c = controller?.takeIf { it.isConnected && it.mediaItemCount > 0 }
        if (c != null) { withContext(Dispatchers.Main) { c.play() }; return true }
        val s = last ?: return false
        play(s)
        return true
    }

    fun stop() {
        scope.launch(Dispatchers.Main) {
            controller?.let { it.stop(); it.clearMediaItems() }
            _ui.update { it.copy(playing = false, buffering = false, streamTitle = null) }
        }
    }

    fun togglePlay() {
        scope.launch {
            val c = controller?.takeIf { it.isConnected }
            if (c != null && c.mediaItemCount > 0) withContext(Dispatchers.Main) { if (c.isPlaying) c.pause() else c.play() }
            else resume()
        }
    }

    /** Leiser, solange Aether zuhört oder spricht. */
    fun duck(on: Boolean) {
        if (ducked == on) return
        ducked = on
        scope.launch(Dispatchers.Main) { controller?.takeIf { it.isConnected }?.volume = if (on) DUCK_VOLUME else 1f }
    }

    fun isFavorite(s: RadioStation) = _favorites.value.any { it.id == s.id }

    fun toggleFavorite(s: RadioStation): Boolean {
        val now = !isFavorite(s)
        _favorites.update { list -> if (now) (list + s).distinctBy { it.id } else list.filterNot { it.id == s.id } }
        persist()
        return now
    }

    companion object { private const val DUCK_VOLUME = 0.15f }
}
