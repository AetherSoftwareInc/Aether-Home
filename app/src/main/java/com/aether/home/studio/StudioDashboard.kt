package com.aether.home.studio

import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.view.TextureView
import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.assistant.AssistantViewModel
import com.aether.home.di.AppContainer
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun StudioDashboard(c: AppContainer, vm: AssistantViewModel, theme: StudioTheme,
    onSettings: () -> Unit, onRadio: () -> Unit, onHousehold: () -> Unit, onDrop: () -> Unit, showControls: Boolean = true) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { now = LocalDateTime.now(); c.studio.expire(); delay(1000) } }
    val weather by c.weather.state.collectAsStateWithLifecycle()
    val household by c.household.state.collectAsStateWithLifecycle()
    val music by c.nowPlaying.state.collectAsStateWithLifecycle()
    val transition = rememberInfiniteTransition(label = "studio")
    val drift by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(16000), RepeatMode.Reverse), label = "ambient")
    val bg = color(theme.background)
    val accent = color(theme.accent)
    BoxWithConstraints(Modifier.fillMaxSize().background(bg)) {
        if (theme.backgroundType == "gradient") {
            val width = with(LocalDensity.current) { maxWidth.toPx() }
            val height = with(LocalDensity.current) { maxHeight.toPx() }
            val angle = Math.toRadians(theme.angle.toDouble() + if (theme.motion) drift * 30 else 0f)
            val radius = kotlin.math.hypot(width, height) / 2
            val dx = kotlin.math.sin(angle).toFloat() * radius
            val dy = -kotlin.math.cos(angle).toFloat() * radius
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(
                theme.colors.map(::color), start = Offset(width / 2 - dx, height / 2 - dy),
                end = Offset(width / 2 + dx, height / 2 + dy),
            )))
        }
        if (theme.media.isNotEmpty() && theme.backgroundType in setOf("image", "video")) {
            val file = c.studio.media(theme.media)
            if (file.isFile && file.extension == "mp4") StudioVideo(file.path)
            else if (file.isFile) {
                val bmp by produceState<android.graphics.Bitmap?>(null, file.path) {
                    value = withContext(Dispatchers.IO) {
                        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 2 })
                    }
                }
                bmp?.let { bitmap ->
                    DisposableEffect(bitmap) { onDispose { bitmap.recycle() } }
                    Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                }
            }
        }
        val canvasWidth = maxWidth
        val canvasHeight = maxHeight
        theme.widgets.forEach { widget ->
            val text = when (widget.kind) {
                "clock" -> now.format(DateTimeFormatter.ofPattern("HH:mm"))
                "date" -> now.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN))
                "weather" -> weather.data?.let { "${it.temperatureC.toInt()}° · ${it.place}" } ?: "Wetter wird geladen"
                "timers" -> household.timers.take(4).joinToString("\n") { timer ->
                    val left = ((timer.endsAtMs - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
                    "%s · %d:%02d".format(timer.label ?: "Timer", left / 60, left % 60)
                }.ifBlank { "Keine Timer aktiv" }
                "shopping" -> household.shopping.filterNot { it.done }.take(4).joinToString("\n") { it.text }
                    .ifBlank { "Einkaufsliste ist leer" }
                "music" -> music?.let { "${it.title}\n${it.artist.orEmpty()}" } ?: "Keine Wiedergabe"
                else -> widget.text
            }
            Box(Modifier.offset(canvasWidth * (widget.x / 100), canvasHeight * (widget.y / 100))
                .size(canvasWidth * (widget.width / 100), canvasHeight * (widget.height / 100))
                .clip(RoundedCornerShape(widget.radius.dp)).background(color(widget.background).copy(alpha = 0.82f))
                .then(if (showControls && widget.action.isNotBlank()) Modifier.clickable { vm.submit(widget.action) } else Modifier)
                .padding(12.dp), contentAlignment = Alignment.Center) {
                Text(text, color = color(widget.color), fontSize = widget.size.sp, maxLines = 4)
            }
        }
        if (showControls) Row(Modifier.align(Alignment.BottomCenter).background(bg.copy(alpha = 0.9f)), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onSettings) { Text("Einstellungen") }
            TextButton(onClick = vm::startVoiceInput) { Text("Sprechen") }
            TextButton(onClick = vm::stopSpeaking) { Text("Stopp") }
            TextButton(onClick = onRadio) { Text("Radio") }
            TextButton(onClick = onHousehold) { Text("Timer") }
            TextButton(onClick = onDrop) { Text("Fast Drop") }
            TextButton(onClick = { c.studio.restore() }) { Text("Vorschau beenden") }
        }
    }
}

private fun color(hex: String) = Color(android.graphics.Color.parseColor(hex))

@Composable
private fun StudioVideo(path: String) {
    val player = remember(path) { MediaPlayer() }
    DisposableEffect(player) { onDispose { runCatching { player.release() } } }
    AndroidView(factory = { context ->
        TextureView(context).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                    runCatching {
                        player.reset()
                        player.setDataSource(path)
                        Surface(texture).let { surface -> player.setSurface(surface); surface.release() }
                        player.isLooping = true
                        player.setVolume(0f, 0f)
                        player.setOnPreparedListener { it.start() }
                        player.prepareAsync()
                    }
                }
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    runCatching { player.setSurface(null); player.reset() }
                    return true
                }
                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {}
                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
            }
        }
    }, modifier = Modifier.fillMaxSize())
}
