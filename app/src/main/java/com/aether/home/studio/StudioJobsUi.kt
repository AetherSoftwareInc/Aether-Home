package com.aether.home.studio

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.aether.home.di.AppContainer
import com.aether.home.sync.LinkPeer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.util.UUID

@Composable
internal fun StudioPresentation(c: AppContainer, job: StudioJob) {
    val studio = c.studio
    DisposableEffect(c.idle) {
        c.idle.hold("studio-presentation")
        onDispose { c.idle.release("studio-presentation") }
    }
    var index by remember(job.id, job.revision) { mutableIntStateOf(0) }
    LaunchedEffect(job.id, job.revision) {
        while (true) {
            delay(6000)
            index = (index + 1) % job.slides.size
        }
    }
    val slide = job.slides[index]
    val bitmap by produceState<Bitmap?>(null, slide.file) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(studio.media(slide.file).path, BitmapFactory.Options().apply { inSampleSize = 2 })
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        bitmap?.let { Image(it.asImageBitmap(), slide.title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        TextButton(onClick = studio.workspace::closePresentation, modifier = Modifier.align(Alignment.TopEnd)) { Text("Schließen") }
        Text(slide.title.ifBlank { job.title }, color = Color.White, modifier = Modifier.align(Alignment.BottomCenter)
            .background(Color.Black.copy(alpha = 0.75f)).padding(12.dp))
    }
}

@Composable
internal fun StudioJobsDialog(c: AppContainer, peer: LinkPeer, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val json = StudioRepository.codec
    var state by remember { mutableStateOf(StudioWorkspaceState()) }
    var selected by remember { mutableStateOf<StudioJob?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun request(operation: String? = null, job: StudioJob? = null, prepare: (suspend () -> StudioJob)? = null) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val input = prepare?.invoke() ?: job
                if (operation != null && input != null) {
                    val body = buildJsonObject {
                        put("operation", operation)
                        put("job", json.encodeToJsonElement(StudioJob.serializer(), input))
                    }
                    val result = c.link.studioRequest(peer, "/v1/studio-job", body.toString()).getOrThrow()
                    json.parseToJsonElement(result).jsonObject["error"]?.let { error(it.jsonPrimitive.content) }
                    selected = json.decodeFromString(StudioJob.serializer(), result)
                }
                val result = c.link.studioRequest(peer, "/v1/studio-workspace").getOrThrow()
                json.parseToJsonElement(result).jsonObject["error"]?.let { error(it.jsonPrimitive.content) }
                state = json.decodeFromString(StudioWorkspaceState.serializer(), result)
                selected = state.jobs.firstOrNull { it.id == selected?.id }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Auftrag konnte nicht geladen werden." }
            finally { busy = false }
        }
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) request("save", prepare = {
            val slides = uris.map { uri ->
                val bitmap = c.vision.load(uri) ?: error("Ein Foto konnte nicht geöffnet werden.")
                val bytes = withContext(Dispatchers.IO) {
                    try {
                        ByteArrayOutputStream().use { output ->
                            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output)) { "Foto konnte nicht vorbereitet werden." }
                            output.toByteArray()
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
                StudioSlide(c.link.uploadStudioPhoto(peer, bytes))
            }
            StudioJob("job_" + UUID.randomUUID(), "Neue Slideshow", slides)
        })
    }
    LaunchedEffect(peer) { request() }
    var confirm by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Aufträge · ${peer.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                TextButton(enabled = !busy, onClick = {
                    photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text("Neue Slideshow aus Fotos") }
                if (state.jobs.isEmpty() && !busy) Text("Auf diesem Gerät sind noch keine Aufträge gespeichert.")
                state.jobs.forEach { job ->
                    TextButton(onClick = { selected = job }, enabled = !busy) { Text(job.title) }
                }
                selected?.let { job ->
                    OutlinedTextField(job.title, { selected = job.copy(title = it.take(100)) }, label = { Text("Titel") }, enabled = !busy)
                    job.slides.forEachIndexed { index, slide ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(slide.title, { title ->
                                selected = job.copy(slides = job.slides.mapIndexed { i, item -> if (i == index) item.copy(title = title.take(120)) else item })
                            }, Modifier.weight(1f), label = { Text("Bild ${index + 1}") }, enabled = !busy)
                            TextButton(enabled = index > 0 && !busy, onClick = {
                                val ordered = job.slides.toMutableList()
                                ordered.add(index - 1, ordered.removeAt(index))
                                selected = job.copy(slides = ordered)
                            }) { Text("↑") }
                        }
                    }
                    Row {
                        TextButton(enabled = !busy, onClick = { request("save", job) }) { Text("Speichern") }
                        TextButton(enabled = !busy, onClick = { request(if (job.status == "paused") "resume" else "pause", job) }) {
                            Text(if (job.status == "paused") "Fortsetzen" else "Pausieren")
                        }
                    }
                    Button(enabled = !busy && job.status != "paused", onClick = { confirm = true }) { Text("Auf Display anzeigen") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Schließen") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { request() }) { Text("Neu laden") } },
    )
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Slideshow auf ${peer.name} anzeigen?") },
        confirmButton = { Button(onClick = { confirm = false; request("present", selected) }) { Text("Anzeigen") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Abbrechen") } },
    )
}
