package com.aether.home.ui.home

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.sync.Outgoing
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.theme.AetherColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Fotos, die Aether gemacht hat (Bilder/Aether), neueste zuerst. Eigene Einträge brauchen keine Speicher-Berechtigung. */
private suspend fun loadAetherPhotos(context: Context): List<Uri> = withContext(Dispatchers.IO) {
    val out = mutableListOf<Uri>()
    val (sel, args) = if (Build.VERSION.SDK_INT >= 29) {
        "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?" to arrayOf("Pictures/Aether%")
    } else {
        "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?" to arrayOf("Aether_%")
    }
    runCatching {
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID), sel, args,
            "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { c -> while (c.moveToNext()) out += ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }
    }
    out
}

private suspend fun loadBitmap(context: Context, uri: Uri, thumb: Boolean): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val thumbnail = if (thumb && Build.VERSION.SDK_INT >= 29) {
            runCatching { context.contentResolver.loadThumbnail(uri, Size(360, 360), null) }.getOrNull()
        } else null
        thumbnail ?: run {
            val resolver = context.contentResolver
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
            val limit = if (thumb) 360 else 1440
            opts.inSampleSize = 1
            while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > limit) opts.inSampleSize *= 2
            opts.inJustDecodeBounds = false
            resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
        }
    }.getOrNull()
}

@Composable
private fun ScreenHeader(title: String, onBack: () -> Unit, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Zurück") }
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

/** Galerie: alle Fotos, die Aether aufgenommen hat. Tippen zeigt das Bild groß. */
@Composable
fun GalleryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val inbox by c.link.inbox.collectAsStateWithLifecycle()
    val local by produceState(initialValue = emptyList<Uri>()) { value = loadAetherPhotos(context) }
    val received = remember(inbox) {
        inbox.filter { it.mime.startsWith("image/") }.mapNotNull { item ->
            c.link.fileOf(item)?.let { c.fileShare.fromPrivateFile(it, item.mime).uri }
        }
    }
    val photos = (received + local).distinct()
    var open by remember { mutableStateOf<Uri?>(null) }
    var exportSource by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val send = fastDropSender { status = it }
    LaunchedEffect(Unit) { c.link.livePeers() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) { destination ->
        val source = exportSource?.let(Uri::parse)
        exportSource = null
        if (source != null && destination != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = context.contentResolver
                    checkNotNull(resolver.openInputStream(source)).use { input ->
                        checkNotNull(resolver.openOutputStream(destination)).use { output -> input.copyTo(output) }
                    }
                }.isSuccess
            }
            status = if (ok) "Bild gespeichert." else "Bild konnte nicht gespeichert werden."
        }
    }
    BackHandler { if (open != null) open = null else onBack() }

    Column(Modifier.fillMaxSize().background(AetherColors.Background)) {
        ScreenHeader(if (open == null) "Bilder" else "Bild ansehen", if (open == null) onBack else ({ open = null; status = null }))
        status?.let { Text(it, color = AetherColors.Accent, modifier = Modifier.padding(horizontal = 16.dp)) }
        val uri = open
        if (uri != null) {
            val picture by produceState<Bitmap?>(null, uri) { value = loadBitmap(context, uri, thumb = false) }
            Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                picture?.let { Image(it.asImageBitmap(), "Bildvorschau", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = {
                    exportSource = uri.toString()
                    export.launch(c.fileShare.describe(uri)?.name ?: "Aether-Bild.jpg")
                }) { Text("Speichern unter …") }
                TextButton(onClick = {
                    val image = c.fileShare.describe(uri)
                    if (image == null) status = "Bild nicht verfügbar."
                    else send(listOf(Outgoing.FileItem(image)))
                }) { Text("Per Fast Drop senden") }
            }
        } else if (photos.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                Text("Hier erscheinen Aether-Fotos und Bilder aus Fast Drop.", color = AetherColors.TextDim)
            }
        } else {
            Text("Aether-Fotos und Fast-Drop-Eingänge", color = AetherColors.TextDim, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(135.dp),
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(photos, key = { it.toString() }) { imageUri ->
                    val bmp by produceState<Bitmap?>(null, imageUri) { value = loadBitmap(context, imageUri, thumb = true) }
                    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(AetherColors.SurfaceHigh).clickable { open = imageUri; status = null }) {
                        bmp?.let { Image(it.asImageBitmap(), "Bild öffnen", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    }
                }
            }
        }
    }
}

/** Aethers eigene Kamera: Live-Bild (Frontkamera zuerst), Auslöser speichert nach Bilder/Aether. */
@Composable
fun AetherCameraScreen(onBack: () -> Unit, onOpenGallery: () -> Unit, saveToGallery: suspend (Bitmap) -> Boolean) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var front by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    BackHandler(onBack = onBack)

    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    LaunchedEffect(granted, front) {
        if (!granted) return@LaunchedEffect
        val provider = ProcessCameraProvider.getInstance(context).let { f -> withContext(Dispatchers.IO) { f.get() } }
        val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
        val selector = if (front && provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        runCatching {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
        }.onFailure { note = "Kamera lässt sich nicht öffnen: ${it.message}" }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() } }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) AndroidView({ previewView }, Modifier.fillMaxSize())
        else Text("Aether braucht Zugriff auf die Kamera.", color = Color.White, modifier = Modifier.align(Alignment.Center))
        ScreenHeader("Kamera", onBack) {
            IconButton(onClick = { front = !front }) { Icon(Icons.Rounded.Cameraswitch, "Kamera wechseln", tint = Color.White) }
            IconButton(onClick = onOpenGallery) { Icon(Icons.Rounded.PhotoLibrary, "Galerie", tint = Color.White) }
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            note?.let { Text(it, color = Color.White, modifier = Modifier.padding(bottom = 10.dp).background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(8.dp)) }
            Box(
                Modifier.size(76.dp).clip(CircleShape).background(if (busy) Color.Gray else Color.White).border(4.dp, AetherColors.Accent, CircleShape)
                    .clickable(enabled = granted && !busy) {
                        busy = true
                        capture.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val rot = image.imageInfo.rotationDegrees
                                var bmp = image.toBitmap()
                                image.close()
                                val m = android.graphics.Matrix().apply {
                                    postRotate(rot.toFloat())
                                    if (front) postScale(-1f, 1f) // wie im Spiegel, so wie man sich im Vorschaubild sieht
                                }
                                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                                scope.launch {
                                    val ok = saveToGallery(bmp)
                                    note = if (ok) "Gespeichert um " + SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date()) else "Speichern fehlgeschlagen."
                                    busy = false
                                }
                            }
                            override fun onError(exception: ImageCaptureException) {
                                note = "Foto fehlgeschlagen: ${exception.message}"; busy = false
                            }
                        })
                    },
            )
            Spacer(Modifier.size(4.dp))
        }
    }
}
