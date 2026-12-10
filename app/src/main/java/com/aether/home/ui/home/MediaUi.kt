package com.aether.home.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.media.RadioStation
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import kotlinx.coroutines.launch

/**
 * Dashboard-Kachel „Läuft gerade“: zeigt Aethers Radio oder – mit Freigabe – was in einer anderen App
 * läuft (Spotify, YouTube Music, Podcasts …), mit Play/Pause/Weiter. Tippen öffnet das Radio.
 */
@Composable
fun NowPlayingTile(modifier: Modifier, onOpenRadio: () -> Unit) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val radio by c.radio.ui.collectAsStateWithLifecycle()
    val other by c.nowPlaying.state.collectAsStateWithLifecycle()
    val external = other?.takeIf { it.packageName != context.packageName && (it.playing || !radio.playing) }

    AetherCard(modifier, title = "Läuft gerade", icon = Icons.Rounded.LibraryMusic, onClick = onOpenRadio, highlighted = radio.playing || other?.playing == true) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Cover(external?.art?.asImageBitmap(), radio.station?.name ?: external?.title)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                when {
                    external != null -> {
                        Text(external.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(external.artist, external.app).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    radio.station != null -> {
                        val st = radio.station!!
                        Text(st.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            radio.error ?: radio.streamTitle ?: if (radio.buffering) "Verbinde …" else if (radio.playing) "Radio" else "Zuletzt gehört",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (radio.error != null) AetherColors.Danger else AetherColors.TextDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    else -> {
                        Text("Nichts läuft", style = MaterialTheme.typography.titleMedium)
                        Text("Sag „Spiel Radio 1LIVE“ oder tippe für Sender.", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim, maxLines = 2)
                    }
                }
            }
            if (external != null) {
                IconButton(onClick = { c.nowPlaying.previous() }) { Icon(Icons.Rounded.SkipPrevious, "Zurück", tint = AetherColors.TextDim) }
                IconButton(onClick = { c.nowPlaying.playPause() }) {
                    Icon(if (external.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (external.playing) "Pause" else "Abspielen", tint = AetherColors.Accent)
                }
                IconButton(onClick = { c.nowPlaying.next() }) { Icon(Icons.Rounded.SkipNext, "Weiter", tint = AetherColors.TextDim) }
            } else if (radio.station != null) {
                if (radio.buffering) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = AetherColors.Accent)
                else IconButton(onClick = { c.radio.togglePlay() }) {
                    Icon(if (radio.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (radio.playing) "Pause" else "Abspielen", tint = AetherColors.Accent)
                }
            }
        }
        if (!c.nowPlaying.hasAccess()) {
            TextButton(onClick = { runCatching { context.startActivity(c.nowPlaying.accessSettingsIntent()) } }) {
                Text("Spotify & Co. anzeigen – Zugriff erlauben", style = MaterialTheme.typography.bodySmall, color = AetherColors.Accent2)
            }
        }
    }
}

@Composable
private fun Cover(art: androidx.compose.ui.graphics.ImageBitmap?, name: String?, size: Int = 56) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(AetherColors.SurfaceHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) Image(art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else if (!name.isNullOrBlank()) Text(initials(name), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = AetherColors.Accent)
        else Icon(Icons.Rounded.Radio, contentDescription = null, tint = AetherColors.TextFaint)
    }
}

private fun initials(name: String): String =
    name.split(' ', '-', '.').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "♪" }

/** Vollansicht Radio: Suche, Favoriten und beliebte Sender in Deutschland. */
@Composable
fun RadioScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val radio by c.radio.ui.collectAsStateWithLifecycle()
    val favorites by c.radio.favorites.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<RadioStation>?>(null) }
    var popular by remember { mutableStateOf<List<RadioStation>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var offline by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val p = c.radio.popular()
        offline = p == null
        popular = p.orEmpty()
    }

    fun runSearch() {
        val q = query.trim()
        if (q.isEmpty()) { results = null; return }
        loading = true
        scope.launch {
            val r = c.radio.search(q)
            offline = r == null
            results = r.orEmpty()
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = Spacing.xl, vertical = Spacing.m)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Zurück", tint = Color.White) }
            Text("Radio", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.padding(top = Spacing.s))
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            // Links: läuft gerade + Favoriten
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                AetherCard(Modifier.fillMaxWidth(), title = "Jetzt", icon = Icons.Rounded.Radio, highlighted = radio.playing) {
                    val st = radio.station
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Cover(null, st?.name, size = 72)
                        Spacer(Modifier.width(Spacing.m))
                        Column(Modifier.weight(1f)) {
                            Text(st?.name ?: "Kein Sender gewählt", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                radio.error ?: radio.streamTitle ?: when {
                                    radio.buffering -> "Verbinde …"
                                    radio.playing -> listOfNotNull(st?.tags?.split(',')?.take(2)?.joinToString(", ")?.ifBlank { null }, st?.bitrate?.takeIf { it > 0 }?.let { "$it kbit/s" }).joinToString(" · ")
                                    else -> "Pausiert"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (radio.error != null) AetherColors.Danger else AetherColors.TextDim,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (st != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { c.radio.togglePlay() }) {
                                Icon(if (radio.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Abspielen/Pause", tint = AetherColors.Accent, modifier = Modifier.size(32.dp))
                            }
                            IconButton(onClick = { c.radio.stop() }) { Icon(Icons.Rounded.Stop, "Stopp", tint = AetherColors.TextDim) }
                            FavButton(st)
                        }
                    }
                }
                AetherCard(Modifier.fillMaxWidth().weight(1f), title = "Favoriten", icon = Icons.Rounded.Star) {
                    if (favorites.isEmpty()) Text("Tippe auf den Stern bei einem Sender oder sag „Sender als Favorit speichern“.", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                    StationList(favorites, radio.station?.id)
                }
            }
            // Rechts: Suche + beliebt
            AetherCard(Modifier.weight(1.3f).fillMaxHeight(), title = if (results != null) "Suchergebnisse" else "Beliebt in Deutschland", icon = Icons.Rounded.Search) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; if (it.isBlank()) results = null },
                    singleLine = true,
                    placeholder = { Text("Sender suchen, z. B. SWR3, Jazz, Antenne …") },
                    trailingIcon = { IconButton(onClick = { runSearch() }) { Icon(Icons.Rounded.Search, "Suchen") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    loading -> CircularProgressIndicator(Modifier.size(28.dp), color = AetherColors.Accent)
                    offline -> Text("Radio-Datenbank nicht erreichbar. Bitte Internetverbindung prüfen.", style = MaterialTheme.typography.bodySmall, color = AetherColors.Danger)
                    results?.isEmpty() == true -> Text("Nichts gefunden.", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                    popular == null && results == null -> CircularProgressIndicator(Modifier.size(28.dp), color = AetherColors.Accent)
                }
                StationList(results ?: popular.orEmpty(), radio.station?.id)
            }
        }
    }
}

@Composable
private fun FavButton(st: RadioStation) {
    val c = LocalAppContainer.current
    val favorites by c.radio.favorites.collectAsStateWithLifecycle()
    val fav = favorites.any { it.id == st.id }
    IconButton(onClick = { c.radio.toggleFavorite(st) }) {
        Icon(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (fav) "Favorit entfernen" else "Als Favorit", tint = if (fav) AetherColors.Warn else AetherColors.TextDim)
    }
}

@Composable
private fun StationList(stations: List<RadioStation>, currentId: String?) {
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(stations, key = { it.id }) { st ->
            val current = st.id == currentId
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (current) AetherColors.AccentDim else Color.Transparent)
                    .clickable { scope.launch { c.radio.play(st) } }
                    .padding(horizontal = Spacing.s, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(null, st.name, size = 36)
                Spacer(Modifier.width(Spacing.s))
                Column(Modifier.weight(1f)) {
                    Text(st.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val info = listOfNotNull(
                        st.tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3).joinToString(", ").ifBlank { null },
                        st.country.ifBlank { null },
                    ).joinToString(" · ")
                    if (info.isNotEmpty()) Text(info, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FavButton(st)
            }
        }
    }
}
