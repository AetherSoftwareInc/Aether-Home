package com.aether.home.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.core.content.ContextCompat
import com.aether.home.core.images.ImageQuery
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

@Serializable
data class ImageLabel(val n: String, val p: Float)

@Serializable
data class IndexedImage(val id: Long, val name: String, val album: String, val date: Long, val labels: List<ImageLabel>)

@Serializable
private data class IndexFile(val version: Int = 1, val images: List<IndexedImage> = emptyList())

data class ImageHit(val uri: Uri, val name: String, val album: String, val score: Float, val labels: List<String>)

data class IndexProgress(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val indexed: Int = 0,
    val message: String? = null,
)

/**
 * LOKALE BILDERSUCHE – Datenschutz: Fotos verlassen nie das Gerät.
 *  1. Suche nach Dateiname, Album und Datum funktioniert sofort (keine Analyse nötig).
 *  2. Motive („Katze“, „Strand“) erkennt ein kleines Bildklassifikationsmodell (MobileNet, ~4 MB,
 *     einmaliger Download) mit TensorFlow Lite direkt auf dem Gerät. Die Analyse läuft nur auf
 *     Wunsch bzw. beim Laden, Bild für Bild, mit einem Thread – das Dashboard bleibt flüssig.
 * Ergebnis-Index: filesDir/images/index.json (nur Labels + Mediathek-ID, keine Bilder).
 */
class ImageIndex(
    private val context: Context,
    private val http: HttpClient,
    private val scope: CoroutineScope,
) {
    private val dir = File(context.filesDir, "images")
    private val indexFile = File(dir, "index.json")
    private val modelDir = File(context.filesDir, "models/image_classifier")
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    private var index: MutableMap<Long, IndexedImage>? = null
    private var job: Job? = null

    private val _progress = MutableStateFlow(IndexProgress())
    val progress: StateFlow<IndexProgress> = _progress.asStateFlow()

    fun hasPermission(): Boolean {
        val perms = if (Build.VERSION.SDK_INT >= 33) {
            listOf(Manifest.permission.READ_MEDIA_IMAGES, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        } else {
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        return perms.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }

    fun permissionToRequest(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    val modelInstalled: Boolean get() = modelFile() != null && labelsFile() != null

    private fun modelFile() = modelDir.listFiles()?.firstOrNull { it.name.endsWith(".tflite") }
    private fun labelsFile() = modelDir.listFiles()?.firstOrNull { it.name.endsWith(".txt") }

    suspend fun indexedCount(): Int = load().size

    private suspend fun load(): MutableMap<Long, IndexedImage> = mutex.withLock {
        index ?: withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString(IndexFile.serializer(), indexFile.readText()).images.associateBy { it.id }.toMutableMap() }
                .getOrDefault(mutableMapOf())
        }.also { index = it }
    }

    private suspend fun save() = mutex.withLock {
        val snapshot = index?.values?.toList() ?: return@withLock
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            val tmp = File(dir, "index.json.tmp")
            tmp.writeText(json.encodeToString(IndexFile.serializer(), IndexFile(images = snapshot)))
            tmp.renameTo(indexFile)
        }
    }

    private data class MediaRow(val id: Long, val name: String, val album: String, val date: Long)

    private suspend fun queryMedia(limit: Int): List<MediaRow> = withContext(Dispatchers.IO) {
        val rows = mutableListOf<MediaRow>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
        )
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, null, null,
                "${MediaStore.Images.Media.DATE_TAKEN} DESC",
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val albumCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
                while (c.moveToNext() && rows.size < limit) {
                    rows += MediaRow(c.getLong(idCol), c.getString(nameCol).orEmpty(), c.getString(albumCol).orEmpty(), c.getLong(dateCol))
                }
            }
        }
        rows
    }

    fun uriOf(id: Long): Uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

    /** Sucht Fotos – Motiv-Labels (falls analysiert) + Dateiname/Album. */
    suspend fun search(query: String, maxResults: Int = 30): List<ImageHit> {
        if (!hasPermission()) return emptyList()
        val media = queryMedia(5_000)
        val idx = load()
        val vocab = ImageQuery.Vocabulary(labels())
        val wanted = vocab.labelsFor(query)
        return media.mapNotNull { row ->
            val labels = idx[row.id]?.labels.orEmpty()
            val score = ImageQuery.score(labels.map { it.n to it.p }, wanted, query, row.name, row.album)
            if (score < 0.15f) null else ImageHit(uriOf(row.id), row.name, row.album, score, labels.take(3).map { it.n })
        }
            .sortedByDescending { it.score }
            .take(maxResults)
    }

    private fun labels(): List<String> = labelsFile()?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    /**
     * Startet die Motiv-Analyse im Hintergrund (abbrechbar). Lädt beim ersten Mal das Modell.
     * @param shouldPause z. B. „nicht am Ladegerät“ – die Analyse wartet dann.
     */
    fun startIndexing(modelUrl: String, maxImages: Int, threads: Int, shouldPause: () -> Boolean) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.Default) {
            try {
                if (!hasPermission()) {
                    _progress.value = IndexProgress(message = "Bitte Zugriff auf Fotos erlauben")
                    return@launch
                }
                if (!modelInstalled) {
                    _progress.value = IndexProgress(running = true, message = "Lade Bildmodell …")
                    val err = downloadModel(modelUrl)
                    if (err != null) {
                        _progress.value = IndexProgress(message = err)
                        return@launch
                    }
                }
                val classifier = Classifier(modelFile()!!, labels(), threads)
                try {
                    val idx = load()
                    val todo = queryMedia(maxImages).filter { it.id !in idx }
                    var done = 0
                    _progress.value = IndexProgress(true, 0, todo.size, idx.size)
                    for (row in todo) {
                        while (isActive && shouldPause()) {
                            _progress.update { it.copy(message = "Pausiert – wartet auf Ladegerät") }
                            delay(30_000)
                        }
                        if (!isActive) break
                        val bitmap = loadSquare(uriOf(row.id), classifier.inputSize)
                        val labels = bitmap?.let { b -> classifier.classify(b).also { b.recycle() } }.orEmpty()
                        mutex.withLock { index?.put(row.id, IndexedImage(row.id, row.name, row.album, row.date, labels)) }
                        done++
                        if (done % 25 == 0) save()
                        _progress.value = IndexProgress(true, done, todo.size, idx.size, null)
                        delay(15) // kleine Atempause für UI und andere Aufgaben
                    }
                    save()
                    _progress.value = IndexProgress(false, done, todo.size, load().size, "Fertig – ${load().size} Fotos analysiert")
                } finally {
                    classifier.close()
                }
            } catch (e: Exception) {
                _progress.value = IndexProgress(message = "Analyse abgebrochen: ${e.message}")
            }
        }
    }

    fun stopIndexing() {
        job?.cancel()
        _progress.update { it.copy(running = false, message = "Angehalten") }
    }

    private suspend fun downloadModel(url: String): String? {
        val zip = File(context.cacheDir, "image_model.zip")
        return when (val r = http.download(url, zip) { p -> _progress.update { it.copy(message = "Lade Bildmodell … ${(p * 100).toInt()} %") } }) {
            is NetResult.Err -> "Bildmodell konnte nicht geladen werden: ${r.error.userMessage()}"
            is NetResult.Ok -> withContext(Dispatchers.IO) {
                try {
                    modelDir.deleteRecursively()
                    modelDir.mkdirs()
                    ZipInputStream(zip.inputStream().buffered()).use { zis ->
                        while (true) {
                            val e = zis.nextEntry ?: break
                            val name = File(e.name).name
                            if (!e.isDirectory && (name.endsWith(".tflite") || name.endsWith(".txt"))) {
                                File(modelDir, name).outputStream().use { zis.copyTo(it) }
                            }
                        }
                    }
                    if (modelInstalled) null else "Bildmodell unvollständig"
                } catch (e: Exception) {
                    "Bildmodell defekt: ${e.message}"
                } finally {
                    zip.delete()
                }
            }
        }
    }

    private fun loadSquare(uri: Uri, size: Int): Bitmap? = runCatching {
        val bmp = if (Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.loadThumbnail(uri, Size(size * 2, size * 2), null)
        } else {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            var sample = 1
            while (opts.outWidth / (sample * 2) >= size && opts.outHeight / (sample * 2) >= size) sample *= 2
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        } ?: return null
        val scaled = Bitmap.createScaledBitmap(bmp, size, size, true)
        if (scaled !== bmp) bmp.recycle()
        scaled
    }.getOrNull()

    /** Vorschaubild für die Ergebnisanzeige. */
    suspend fun thumbnail(uri: Uri, px: Int): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                context.contentResolver.loadThumbnail(uri, Size(px, px), null)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Thumbnails.getThumbnail(context.contentResolver, ContentUris.parseId(uri), MediaStore.Images.Thumbnails.MINI_KIND, null)
            }
        }.getOrNull()
    }

    /**
     * „Was siehst du?“: klassifiziert ein einzelnes Kamerabild (lädt das kleine Bildmodell bei Bedarf einmalig).
     * Gibt (Label, Wahrscheinlichkeit) und die komplette Labelliste zurück – oder einen Fehlertext.
     */
    suspend fun classifyBitmap(bitmap: Bitmap, modelUrl: String): Result<Pair<List<Pair<String, Float>>, List<String>>> = withContext(Dispatchers.Default) {
        runCatching {
            if (!modelInstalled) downloadModel(modelUrl)?.let { error(it) }
            val classifier = Classifier(modelFile()!!, labels(), threads = 2)
            try {
                // Mittig quadratisch zuschneiden, dann auf die Eingangsgröße skalieren.
                val side = minOf(bitmap.width, bitmap.height)
                val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
                val scaled = Bitmap.createScaledBitmap(square, classifier.inputSize, classifier.inputSize, true)
                val top = classifier.classify(scaled).map { it.n to it.p }
                if (scaled !== square) scaled.recycle()
                if (square !== bitmap) square.recycle()
                top to labels()
            } finally {
                classifier.close()
            }
        }
    }

    /** Dünner Wrapper um TensorFlow Lite – erkennt quantisierte (uint8) und Float-Modelle automatisch. */
    private class Classifier(model: File, private val labels: List<String>, threads: Int) {
        private val interpreter = Interpreter(model, Interpreter.Options().setNumThreads(threads.coerceIn(1, 4)))
        private val input = interpreter.getInputTensor(0)
        val inputSize: Int = input.shape()[1]
        private val quantInput = input.dataType() == DataType.UINT8
        private val output = interpreter.getOutputTensor(0)
        private val classes = output.shape().last()
        private val quantOutput = output.dataType() == DataType.UINT8
        private val inBuf: ByteBuffer = ByteBuffer.allocateDirect(inputSize * inputSize * 3 * if (quantInput) 1 else 4).order(ByteOrder.nativeOrder())
        private val pixels = IntArray(inputSize * inputSize)

        fun classify(bitmap: Bitmap): List<ImageLabel> {
            inBuf.rewind()
            bitmap.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
            for (p in pixels) {
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (quantInput) {
                    inBuf.put(r.toByte()); inBuf.put(g.toByte()); inBuf.put(b.toByte())
                } else {
                    inBuf.putFloat((r - 127.5f) / 127.5f); inBuf.putFloat((g - 127.5f) / 127.5f); inBuf.putFloat((b - 127.5f) / 127.5f)
                }
            }
            val scores = FloatArray(classes)
            if (quantOutput) {
                val out = arrayOf(ByteArray(classes))
                interpreter.run(inBuf, out)
                for (i in 0 until classes) scores[i] = (out[0][i].toInt() and 0xFF) / 255f
            } else {
                val out = arrayOf(FloatArray(classes))
                interpreter.run(inBuf, out)
                out[0].copyInto(scores)
            }
            return scores.indices.sortedByDescending { scores[it] }.take(5)
                .filter { scores[it] >= 0.05f && it < labels.size }
                .map { ImageLabel(labels[it].lowercase(), (scores[it] * 1000).toInt() / 1000f) }
        }

        fun close() = interpreter.close()
    }
}
