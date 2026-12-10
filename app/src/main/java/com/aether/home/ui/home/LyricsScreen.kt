package com.aether.home.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.media.Lrc
import com.aether.home.core.media.Lyrics
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.theme.AetherColors
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder

/** Songtexte von LRCLIB (frei, ohne Konto). Es werden nur Titel, Künstler und Länge gesendet. */
object LyricsSource {
    private val cache = HashMap<String, Lyrics?>()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetch(http: HttpClient, title: String, artist: String?, durationMs: Long): Lyrics? {
        val key = "$artist|$title"
        if (cache.containsKey(key)) return cache[key]
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val base = "https://lrclib.net/api/get?track_name=${enc(title)}" + (artist?.let { "&artist_name=${enc(it)}" } ?: "")
        val withDuration = if (durationMs > 0) "$base&duration=${durationMs / 1000}" else base
        val body = (http.getText(withDuration) as? NetResult.Ok)?.value
            ?: (http.getText(base) as? NetResult.Ok)?.value // Länge weicht je nach App leicht ab
        val result = body?.let { parse(it) }
        cache[key] = result
        return result
    }

    private fun parse(body: String): Lyrics? = runCatching {
        val o = json.parseToJsonElement(body) as JsonObject
        if (o["instrumental"]?.jsonPrimitive?.booleanOrNull == true) return Lyrics(emptyList(), synced = false, instrumental = true)
        val synced = o["syncedLyrics"]?.jsonPrimitive?.contentOrNull
        val plain = o["plainLyrics"]?.jsonPrimitive?.contentOrNull
        when {
            !synced.isNullOrBlank() -> Lyrics(Lrc.parse(synced), synced = true)
            !plain.isNullOrBlank() -> Lyrics(Lrc.plain(plain), synced = false)
            else -> null
        }
    }.getOrNull()
}

/** Songtext zum laufenden Lied – bei getimten Texten läuft die aktuelle Zeile mit. */
@Composable
fun LyricsScreen(onBack: () -> Unit) {
    val c = LocalAppContainer.current
    val np by c.nowPlaying.state.collectAsStateWithLifecycle()
    var lyrics by remember { mutableStateOf<Lyrics?>(null) }
    var loading by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    val list = rememberLazyListState()
    BackHandler(onBack = onBack)

    LaunchedEffect(Unit) { c.nowPlaying.refresh() }
    LaunchedEffect(np?.title, np?.artist) {
        val now = np ?: run { lyrics = null; return@LaunchedEffect }
        loading = true
        lyrics = LyricsSource.fetch(c.http, now.title, now.artist, now.durationMs)
        loading = false
    }
    LaunchedEffect(lyrics) {
        while (lyrics?.synced == true) { position = c.nowPlaying.positionMs(); delay(200) }
    }
    val lines = lyrics?.lines.orEmpty()
    val current = if (lyrics?.synced == true) Lrc.indexAt(lines, position + 250) else -1
    LaunchedEffect(current) { if (current >= 0) list.animateScrollToItem((current - 3).coerceAtLeast(0)) }

    Column(Modifier.fillMaxSize().background(AetherColors.Background)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Zurück") }
            Column(Modifier.weight(1f)) {
                Text(np?.title ?: "Gerade läuft nichts", style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                np?.artist?.let { Text(it, color = AetherColors.TextDim, style = MaterialTheme.typography.bodyMedium, maxLines = 1) }
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when {
                np == null -> Text("Starte Musik, dann erscheint hier der Songtext.\n(Aether braucht dafür den Zugriff „Läuft gerade“.)", color = AetherColors.TextDim, textAlign = TextAlign.Center)
                loading -> Text("Suche Songtext …", color = AetherColors.TextDim)
                lyrics?.instrumental == true -> Text("Instrumental – kein Text.", color = AetherColors.TextDim)
                lines.isEmpty() -> Text("Für diesen Song hab ich keinen Text gefunden.", color = AetherColors.TextDim)
                else -> LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 32.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    itemsIndexed(lines) { i, line ->
                        val active = i == current
                        val color by animateColorAsState(
                            when {
                                lyrics?.synced != true -> AetherColors.Text
                                active -> AetherColors.Accent
                                i < current -> AetherColors.TextDim
                                else -> AetherColors.Text.copy(alpha = 0.7f)
                            },
                            label = "lyric",
                        )
                        Text(
                            line.text.ifBlank { "♪" },
                            color = color,
                            textAlign = TextAlign.Center,
                            style = if (active) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}
