package com.aether.home.ui.screensaver

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import kotlin.math.abs
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aether.home.core.screensaver.CardLayout
import com.aether.home.core.screensaver.Decoration
import com.aether.home.core.screensaver.ScreensaverScheduler
import com.aether.home.core.screensaver.ScreensaverSlot
import com.aether.home.core.screensaver.ScreensaverTab
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.LocalPowerProfile
import com.aether.home.ui.components.motion
import com.aether.home.ui.components.shiftHue
import com.aether.home.ui.theme.AetherColors
import kotlinx.coroutines.delay

/**
 * Bildschirmschoner: rotiert durch 20 Karten. Reihenfolge und Aussehen plant der
 * [ScreensaverScheduler] (core) – jede Karte wirkt pro Durchlauf leicht anders
 * (Layout, Dekoration, Farbton ±18°, Position, Größe). Die Positionsvariation dient
 * zugleich als Einbrennschutz für OLED-Displays.
 *
 * Performance: Nur die sichtbare Karte ist komponiert; Ticker (Uhr) laufen nur in dieser Karte,
 * Wechselintervall/Animationen/Helligkeit kommen aus dem Energieprofil.
 */
/** Wetter älter als 6 h bzw. Nachrichten älter als 12 h werden nicht mehr gezeigt. */
private const val WEATHER_MAX_AGE_MS = 6 * 60 * 60_000L
private const val NEWS_MAX_AGE_MS = 12 * 60 * 60_000L
private fun fresh(fetchedAtMs: Long, maxAge: Long = WEATHER_MAX_AGE_MS) = fetchedAtMs > 0 && System.currentTimeMillis() - fetchedAtMs < maxAge

@Composable
fun ScreensaverScreen() {
    val c = LocalAppContainer.current
    val profile = LocalPowerProfile.current
    val studioTheme by c.studio.theme.collectAsStateWithLifecycle()
    if (studioTheme?.screensaver == true) {
        val vm: com.aether.home.assistant.AssistantViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
            factory = com.aether.home.assistant.AssistantViewModel.factory(c))
        com.aether.home.studio.StudioDashboard(c, vm, studioTheme!!, {}, {}, {}, {}, showControls = false)
        return
    }
    val scheduler = remember { ScreensaverScheduler(seed = System.currentTimeMillis()) }

    // Online-Karten nur zeigen, wenn Daten vorliegen (auch zwischengespeicherte, offline).
    val isAvailable: (ScreensaverTab) -> Boolean = { tab ->
        when (tab) {
            ScreensaverTab.WEATHER_NOW -> c.weather.state.value.data.let { it != null && fresh(c.weather.state.value.fetchedAtMs) }
            ScreensaverTab.WEATHER_FORECAST -> c.weather.state.value.data?.daily?.any { it.date.isAfter(java.time.LocalDate.now()) } == true
            ScreensaverTab.SUN_TIMES -> c.weather.state.value.data?.daily?.any { it.date == java.time.LocalDate.now() } == true
            // „Läuft gerade“ nur, wenn wirklich etwas spielt.
            ScreensaverTab.NOW_PLAYING -> c.nowPlaying.state.value?.playing == true || c.radio.ui.value.playing
            ScreensaverTab.NEWS_TOP, ScreensaverTab.NEWS_BRIEFING -> !c.news.state.value.data.isNullOrEmpty() && fresh(c.news.state.value.fetchedAtMs, NEWS_MAX_AGE_MS)
            else -> true
        }
    }
    var slot by remember { mutableStateOf(scheduler.next(isAvailable)) }
    LaunchedEffect(profile.screensaverRotationMs) {
        while (true) {
            delay(profile.screensaverRotationMs)
            slot = scheduler.next(isAvailable)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Berührungen verbrauchen, damit der "Aufweck-Tipp" nichts darunter auslöst.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            },
    ) {
        AnimatedContent(
            targetState = slot,
            contentKey = { it.index },
            transitionSpec = {
                (fadeIn(profile.motion(900)) + scaleIn(profile.motion(900), initialScale = 0.98f)) togetherWith
                    fadeOut(profile.motion(500))
            },
            label = "screensaver",
        ) { s ->
            ScreensaverCard(s, tabContent(s), dim = profile.screensaverDim)
        }
        Text(
            "${slot.tab.title} · Tippen zum Zurückkehren",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.35f * profile.screensaverDim),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
        )
    }
}

@Composable
private fun ScreensaverCard(slot: ScreensaverSlot, content: TabContent, dim: Float) {
    val v = slot.variation
    val accent = AetherColors.Accent
    val shape = RoundedCornerShape(28.dp)
    // Einbrennschutz: Karte (u. a. die Nachtuhr) wandert dauerhaft langsam in einer weichen Schleife.
    val drift = androidx.compose.animation.core.rememberInfiniteTransition(label = "drift")
    val phaseX by drift.animateFloat(
        0f, (2 * Math.PI).toFloat(),
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(97_000, easing = androidx.compose.animation.core.LinearEasing)),
        label = "driftX",
    )
    val phaseY by drift.animateFloat(
        0f, (2 * Math.PI).toFloat(),
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(71_000, easing = androidx.compose.animation.core.LinearEasing)),
        label = "driftY",
    )

    Box(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 36.dp)) {
        Box(
            Modifier
                .align(BiasAlignment(0f, 0f))
                .fillMaxWidth(0.74f)
                .fillMaxHeight(0.8f)
                .graphicsLayer {
                    scaleX = v.scale
                    scaleY = v.scale
                    alpha = dim
                    translationX = kotlin.math.sin(phaseX) * 24.dp.toPx()
                    translationY = kotlin.math.cos(phaseY) * 16.dp.toPx()
                }
                .decoration(v.decoration, accent, shape)
                .clip(shape)
                .background(AetherColors.Surface.copy(alpha = 0.55f))
                .padding(32.dp),
        ) {
            when (v.layout) {
                CardLayout.CENTERED -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Header(slot.tab.title, content.icon, accent)
                    Spacer(Modifier.height(14.dp))
                    Main(content, accent, centered = true)
                }
                CardLayout.HERO_LEFT -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    HeroGlyph(content, accent, 96.dp)
                    Spacer(Modifier.width(32.dp))
                    Column {
                        Header(slot.tab.title, null, accent)
                        Spacer(Modifier.height(10.dp))
                        Main(content, accent, centered = false)
                    }
                }
                CardLayout.SPLIT -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Header(slot.tab.title, content.icon, accent)
                        Spacer(Modifier.height(10.dp))
                        Headline(content, accent)
                        content.subline?.let { Text(it, color = AetherColors.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                    VerticalDivider(Modifier.padding(horizontal = 24.dp).fillMaxHeight(0.7f), color = accent.copy(alpha = 0.35f))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Details(content, accent)
                    }
                }
                CardLayout.CORNER -> Box(Modifier.fillMaxSize()) {
                    Header(slot.tab.title, null, accent, Modifier.align(Alignment.TopStart))
                    Box(Modifier.align(Alignment.TopEnd).graphicsLayer { alpha = 0.55f }) { HeroGlyph(content, accent, 104.dp) }
                    Column(Modifier.align(Alignment.BottomStart)) { Main(content, accent, centered = false) }
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, icon: ImageVector?, accent: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(title.uppercase(), style = MaterialTheme.typography.labelLarge, letterSpacing = 3.sp, color = accent)
    }
}

@Composable
private fun Main(content: TabContent, accent: Color, centered: Boolean) {
    Column(horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
        if (content.visual == TabVisual.BREATH) BreathingCircle(accent) else Headline(content, accent)
        content.subline?.let {
            Text(it, style = MaterialTheme.typography.titleMedium, color = AetherColors.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(10.dp))
        Details(content, accent)
    }
}

@Composable
private fun Headline(content: TabContent, accent: Color) {
    Text(
        content.headline,
        fontSize = if (content.compact) 28.sp else 60.sp,
        lineHeight = if (content.compact) 34.sp else 64.sp,
        color = AetherColors.Text,
        maxLines = if (content.compact) 3 else 1,
        overflow = TextOverflow.Ellipsis,
    )
    content.progress?.let {
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { it },
            color = accent,
            trackColor = accent.copy(alpha = 0.15f),
            modifier = Modifier.width(260.dp).height(6.dp).clip(RoundedCornerShape(3.dp)),
        )
    }
}

@Composable
private fun Details(content: TabContent, accent: Color) {
    content.details.take(5).forEach { line ->
        Text(line, style = MaterialTheme.typography.bodyLarge, color = AetherColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    content.note?.let {
        Spacer(Modifier.height(6.dp))
        Text(it, style = MaterialTheme.typography.bodySmall, color = accent.copy(alpha = 0.8f))
    }
}

/** Atem-Übung; im Energiesparmodus statisch. */
@Composable
private fun BreathingCircle(accent: Color) {
    val profile = LocalPowerProfile.current
    val scale = if (profile.animationsEnabled) {
        rememberInfiniteTransition(label = "breath")
            .animateFloat(0.55f, 1f, infiniteRepeatable(tween(4_000), RepeatMode.Reverse), label = "breathScale")
    } else {
        null
    }
    Box(Modifier.size(120.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(120.dp)
                .graphicsLayer {
                    val s = scale?.value ?: 0.8f
                    scaleX = s
                    scaleY = s
                }
                .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.6f), Color.Transparent)), CircleShape),
        )
    }
}

private fun Modifier.decoration(d: Decoration, accent: Color, shape: Shape): Modifier = when (d) {
    Decoration.NONE -> this
    Decoration.FRAME -> border(1.dp, accent.copy(alpha = 0.45f), shape)
    Decoration.GLOW -> drawBehind {
        val center = Offset(size.width * 0.2f, size.height * 0.25f)
        val radius = size.maxDimension * 0.6f
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.22f), Color.Transparent), center, radius), radius, center)
    }
    Decoration.UNDERLINE -> drawBehind {
        val h = 4.dp.toPx()
        drawRect(accent.copy(alpha = 0.7f), topLeft = Offset(0f, size.height - h), size = Size(size.width * 0.3f, h))
    }
}

/** Großes Symbol einer Karte – beim Mond wird die aktuelle Phase gezeichnet. */
@Composable
private fun HeroGlyph(content: TabContent, accent: Color, size: androidx.compose.ui.unit.Dp) {
    val moon = content.moon
    if (moon != null) {
        MoonGlyph(moon.illumination.toFloat(), moon.waxing, Modifier.size(size))
    } else {
        Icon(content.icon, contentDescription = null, tint = accent, modifier = Modifier.size(size))
    }
}

/**
 * Mondphase als Vektorzeichnung: dunkle Scheibe + beleuchteter Teil (Halbkreis + Ellipse).
 * Zunehmend = rechte Seite hell (Nordhalbkugel).
 */
@Composable
private fun MoonGlyph(illumination: Float, waxing: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val r = size.minDimension / 2f
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(Color(0xFF2A3344), r, c)
        val lit = Path().apply {
            // Beleuchtete Hälfte
            addArc(androidx.compose.ui.geometry.Rect(c.x - r, c.y - r, c.x + r, c.y + r), if (waxing) -90f else 90f, 180f)
        }
        val k = (1f - 2f * illumination.coerceIn(0f, 1f)) // 1 = neu, 0 = halb, -1 = voll
        val ew = abs(k) * r
        val oval = androidx.compose.ui.geometry.Rect(c.x - ew, c.y - r, c.x + ew, c.y + r)
        val moonLight = Color(0xFFE9EEF6)
        drawPath(lit, moonLight)
        if (k > 0f) {
            // Sichel: Ellipse in Schattenfarbe über der hellen Hälfte
            drawOval(Color(0xFF2A3344), topLeft = oval.topLeft, size = oval.size)
        } else {
            // Mehr als halb: Ellipse in Lichtfarbe auf der dunklen Seite
            drawOval(moonLight, topLeft = oval.topLeft, size = oval.size)
        }
        drawCircle(Color.White.copy(alpha = 0.08f), r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = r * 0.04f))
    }
}
