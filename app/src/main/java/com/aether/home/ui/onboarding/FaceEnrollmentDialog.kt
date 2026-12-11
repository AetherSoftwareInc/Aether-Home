package com.aether.home.ui.onboarding

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.media.FaceDetector
import android.os.SystemClock
import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aether.home.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

@Composable
internal fun FaceEnrollmentDialog(container: AppContainer, name: String, onClose: (Boolean) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val folder = remember(context) { File(context.noBackupFilesDir, "face-profiles") }
    val profileFile = remember(folder, name) {
        val id = MessageDigest.getInstance("SHA-256").digest(name.lowercase(java.util.Locale.ROOT).toByteArray())
            .joinToString("") { "%02x".format(it) }
        AtomicFile(File(folder, "$id.json"))
    }
    var hasProfile by remember(profileFile) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(profileFile) {
        hasProfile = withContext(Dispatchers.IO) { profileFile.baseFile.isFile }
    }
    var scanning by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    val finish by rememberUpdatedState(onClose)
    val previewView = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) scanning = true else message = "Kamerazugriff wurde nicht freigegeben."
    }

    LaunchedEffect(scanning) {
        if (!scanning) return@LaunchedEffect
        seconds = 0
        message = null
        try {
            val jpg = container.presence.withCameraReleased {
                val provider = withContext(Dispatchers.IO) { ProcessCameraProvider.getInstance(context).get() }
                val camera = CameraSelector.DEFAULT_FRONT_CAMERA
                check(provider.hasCamera(camera)) { "Frontkamera fehlt." }
                val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                val worker = Executors.newSingleThreadExecutor()
                val frames = Channel<FaceFrame>(Channel.CONFLATED)
                var lastFrameAt = 0L
                analysis.setAnalyzer(worker) { image ->
                    try {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastFrameAt >= 500) {
                            lastFrameAt = now
                            frames.trySend(FaceFrame(now, runCatching { centeredFace(image) }.getOrNull()))
                        }
                    } finally {
                        image.close()
                    }
                }
                try {
                    provider.bindToLifecycle(owner, camera, preview, analysis)
                    withTimeoutOrNull(45_000) {
                        var startedAt = 0L
                        var previousAt = 0L
                        while (true) {
                            val frame = frames.receive()
                            val portrait = frame.portrait
                            if (portrait == null || frame.time - previousAt > 1_600) startedAt = 0
                            if (portrait != null && startedAt == 0L) startedAt = frame.time
                            previousAt = frame.time
                            seconds = if (startedAt == 0L) 0 else ((frame.time - startedAt) / 1_000).toInt().coerceIn(0, 10)
                            if (seconds == 10 && portrait != null) return@withTimeoutOrNull portrait
                        }
                        @Suppress("UNREACHABLE_CODE")
                        null
                    }
                } finally {
                    analysis.clearAnalyzer()
                    provider.unbind(preview, analysis)
                    frames.close()
                    worker.shutdown()
                }
            }
            if (jpg == null) {
                message = "Das Gesicht war nicht lange genug im Kreis. Du kannst es erneut versuchen."
                scanning = false
                return@LaunchedEffect
            }
            if (container.presence.privacy || container.guestMode) {
                finish(false)
                return@LaunchedEffect
            }
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                check(folder.isDirectory || folder.mkdirs())
                val record = JSONObject().put("name", name)
                    .put("portrait", android.util.Base64.encodeToString(jpg, android.util.Base64.NO_WRAP))
                val stream = profileFile.startWrite()
                try {
                    stream.write(record.toString().toByteArray())
                    profileFile.finishWrite(stream)
                } catch (e: Exception) {
                    profileFile.failWrite(stream)
                    throw e
                }
            }
            finish(true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = "Der Scan konnte nicht abgeschlossen werden. Prüfe, ob die Frontkamera frei ist."
            scanning = false
        }
    }

    Dialog(onDismissRequest = { finish(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(scanning, window) {
            val previous = window?.attributes?.screenBrightness
            if (scanning && window != null) window.attributes = window.attributes.apply { screenBrightness = 1f }
            onDispose {
                if (window != null && previous != null) window.attributes = window.attributes.apply { screenBrightness = previous }
            }
        }
        val ink = if (scanning) Color.Black else MaterialTheme.colorScheme.onSurface
        BoxWithConstraints(
            Modifier.fillMaxSize().background(if (scanning) Color.White else MaterialTheme.colorScheme.surface).padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            val diameter = (maxHeight * 0.52f).coerceIn(96.dp, 280.dp)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Gesichtsprofil für $name", color = ink, style = MaterialTheme.typography.titleLarge)
                if (scanning) {
                    AndroidView(factory = { previewView }, modifier = Modifier.size(diameter).clip(CircleShape)
                        .background(Color.Black).border(3.dp, Color.DarkGray, CircleShape))
                    Text("Gesicht im Kreis halten · $seconds / 10 Sek.", color = ink)
                } else {
                    Text("Der Bildschirm wird für den Scan weiß und sehr hell. Aether speichert das Profilbild lokal auf diesem Gerät.", color = ink)
                }
                message?.let { Text(it, color = ink) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { finish(false) }) { Text("Abbrechen") }
                    if (!scanning && hasProfile) TextButton(onClick = { confirmDelete = true }) { Text("Profil löschen") }
                    if (!scanning) Button(onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
                        else ask.launch(Manifest.permission.CAMERA)
                    }) { Text("Scan starten") }
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Gesichtsprofil für $name löschen?") },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                scope.launch {
                    hasProfile = withContext(Dispatchers.IO) {
                        profileFile.delete()
                        profileFile.baseFile.isFile
                    }
                    message = if (hasProfile) "Profil konnte nicht gelöscht werden." else "Profil wurde gelöscht."
                }
            }) { Text("Löschen") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Abbrechen") } },
    )
}

private data class FaceFrame(val time: Long, val portrait: ByteArray?)

private fun centeredFace(image: ImageProxy): ByteArray? {
    val sensor = image.toBitmap()
    val portrait = try {
        val side = minOf(sensor.width, sensor.height)
        val crop = Bitmap.createBitmap(sensor, (sensor.width - side) / 2, (sensor.height - side) / 2, side, side,
            Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }, true)
        try {
            Bitmap.createScaledBitmap(crop, 240, 240, true).let { scaled ->
                if (scaled === crop) scaled.copy(Bitmap.Config.ARGB_8888, false) else scaled
            }
        } finally {
            if (crop !== sensor) crop.recycle()
        }
    } finally {
        sensor.recycle()
    }
    val sample = Bitmap.createBitmap(240, 240, Bitmap.Config.RGB_565)
    try {
        Canvas(sample).drawBitmap(portrait, null, RectF(0f, 0f, 240f, 240f), Paint())
        val faces = arrayOfNulls<FaceDetector.Face>(2)
        if (FaceDetector(240, 240, faces.size).findFaces(sample, faces) != 1) return null
        val face = faces.firstOrNull() ?: return null
        val center = PointF().also { face.getMidPoint(it) }
        if (center.x !in 65f..175f || center.y !in 55f..160f || face.eyesDistance() !in 28f..90f) return null
        return ByteArrayOutputStream().use { out ->
            if (portrait.compress(Bitmap.CompressFormat.JPEG, 85, out)) out.toByteArray() else null
        }
    } finally {
        sample.recycle()
        portrait.recycle()
    }
}
