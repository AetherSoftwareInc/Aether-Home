package com.aether.home.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.aether.home.ai.CloudException
import com.aether.home.ai.CloudLlm
import com.aether.home.core.ai.SentenceStream
import com.aether.home.core.cloud.CloudMessage
import com.aether.home.core.vision.CodeHit
import com.aether.home.core.vision.OfflineVision
import com.aether.home.core.vision.VisionMode
import com.aether.home.core.vision.VisionRequest
import com.aether.home.core.vision.VisionRequests
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.max

/** Ergebnis einer Bildanalyse. [imageFile]: verkleinerte Kopie im Cache (für die Karte). */
data class VisionResult(val text: String, val cloud: Boolean, val imageFile: File?, val streamed: Boolean, val note: String? = null)

/**
 * Bildanalyse – SambaNova Vision zuerst, ML Kit als Offline-Ausweichlösung.
 *  - Das Bild wird auf max. 1024 px verkleinert, als JPEG (~80 %) nur im App-Cache abgelegt und als
 *    Base64-Data-URL an SambaNova gesendet. Nichts landet in der Galerie.
 *  - Offline: Texterkennung, Bild-Labels und Barcode/QR – jeweils kurz geladen und sofort wieder geschlossen
 *    (kein schweres Vision-LLM im RAM).
 */
class VisionService(
    private val context: Context,
    private val cloud: CloudLlm,
    private val files: FileShare,
) {
    /** Vom Assistenten gesetzt: Sätze sofort vorlesen (Streaming-TTS). null = nicht sprechen. */
    @Volatile var speaker: ((String) -> Unit)? = null

    private val dir get() = File(context.cacheDir, "share").apply { mkdirs() }

    /**
     * Analysiert [bitmap] (wird hier NICHT recycelt). [allowCloud] = Konnektor-Einstellung „Cloud-Bildanalyse“.
     */
    suspend fun analyze(bitmap: Bitmap, request: VisionRequest, brief: Boolean, allowCloud: Boolean): VisionResult {
        val scaled = withContext(Dispatchers.Default) { scaleDown(bitmap, MAX_EDGE) }
        try {
            val file = withContext(Dispatchers.IO) { save(scaled) }
            file?.let { files.setRecentImage(it) }
            var note: String? = null
            if (allowCloud && cloud.cloudAllowed()) {
                try {
                    val sentences = SentenceStream()
                    val text = StringBuilder()
                    val speak = speaker
                    val imageUrl = withContext(Dispatchers.IO) { dataUrl(file, scaled) }
                    val raw = cloud.stream(
                        listOf(CloudMessage("user", VisionRequests.prompt(request, brief), imageUrl)),
                        vision = true,
                        maxTokens = if (request.mode == VisionMode.READ) 900 else if (brief) 160 else 420,
                        temperature = 0.3f,
                    ) { piece ->
                        text.append(piece)
                        if (speak != null) sentences.feed(text.toString()).forEach(speak)
                    }
                    if (speak != null) sentences.finish(raw)?.let(speak)
                    return VisionResult(clean(raw), cloud = true, imageFile = file, streamed = speak != null)
                } catch (e: CloudException) {
                    Log.w(TAG, "Vision-Cloud nicht verfügbar: ${e.message}")
                    note = "Cloud nicht erreichbar – lokale Erkennung."
                }
            }
            val text = offline(scaled, request.mode)
            return VisionResult(text, cloud = false, imageFile = file, streamed = false, note = note)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    /** Offline mit ML Kit: nur die Bausteine, die der Modus braucht – nacheinander, damit der RAM klein bleibt. */
    suspend fun offline(bitmap: Bitmap, mode: VisionMode): String {
        val image = InputImage.fromBitmap(bitmap, 0)
        val codes = scanCodes(image)
        val text = recognizeText(image)
        val labels = if (mode == VisionMode.READ) emptyList() else label(image)
        return OfflineVision.compose(mode, text, labels, codes)
    }

    private suspend fun recognizeText(image: InputImage): String? {
        val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try { await(client.process(image))?.text } finally { client.close() }
    }

    private suspend fun label(image: InputImage): List<Pair<String, Float>> {
        val client = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.5f).build())
        return try { await(client.process(image)).orEmpty().map { it.text to it.confidence } } finally { client.close() }
    }

    private suspend fun scanCodes(image: InputImage): List<CodeHit> {
        val client = BarcodeScanning.getClient()
        return try {
            await(client.process(image)).orEmpty().mapNotNull { b ->
                val value = b.displayValue ?: b.rawValue ?: return@mapNotNull null
                val kind = when (b.valueType) {
                    Barcode.TYPE_URL -> "url"
                    Barcode.TYPE_WIFI -> "wifi"
                    Barcode.TYPE_PRODUCT, Barcode.TYPE_ISBN -> "product"
                    else -> "text"
                }
                val format = if (b.format == Barcode.FORMAT_QR_CODE) "QR_CODE" else "BARCODE"
                CodeHit(format, if (kind == "wifi") (b.wifi?.ssid ?: "") else value, kind)
            }
        } finally {
            client.close()
        }
    }

    private suspend fun <T> await(task: Task<T>): T? = suspendCancellableCoroutine { cont ->
        task.addOnSuccessListener { if (cont.isActive) cont.resume(it) }
            .addOnFailureListener { if (cont.isActive) cont.resume(null) }
            .addOnCanceledListener { if (cont.isActive) cont.resume(null) }
    }

    // ───────────── Bilder laden & vorbereiten ─────────────

    /** Bild aus einer content://-URI (Share-Sheet, Quick-Drop) speichersparend laden. */
    suspend fun load(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE) }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

    suspend fun load(file: File): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE) })
        }.getOrNull()
    }

    private fun sampleSize(w: Int, h: Int, maxEdge: Int): Int {
        var s = 1
        while (max(w, h) / (s * 2) >= maxEdge) s *= 2
        return s
    }

    private fun scaleDown(b: Bitmap, maxEdge: Int): Bitmap {
        val edge = max(b.width, b.height)
        if (edge <= maxEdge) return b
        val f = maxEdge.toFloat() / edge
        return Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
    }

    private fun save(b: Bitmap): File? = runCatching {
        // Eine einzige, immer überschriebene Datei – kein Bildarchiv.
        val f = File(dir, "aether_bild.jpg")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        f
    }.getOrNull()

    private fun dataUrl(file: File?, b: Bitmap): String {
        val bytes = file?.takeIf { it.exists() }?.readBytes()
            ?: ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
        return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /** Markdown-Reste entfernen (die Antwort wird vorgelesen). */
    private fun clean(s: String): String = s.replace(Regex("[*_#`]+"), "").replace(Regex("\\n{2,}"), "\n").trim()

    companion object {
        /** Antwort-Karte fürs Dashboard (mit dem analysierten Bild). */
        fun card(r: VisionResult, mode: VisionMode): com.aether.home.core.cards.AnswerCard {
            val title = when (mode) {
                VisionMode.READ -> "Vorgelesen"
                VisionMode.EXPLAIN -> "Erklärung"
                VisionMode.ANALYZE -> "Bildanalyse"
                VisionMode.IDENTIFY -> "Was ist das?"
                VisionMode.DESCRIBE -> "Was ich sehe"
            }
            val lines = r.text.split(Regex("(?<=[.!?])\\s+|\\n")).map { it.trim() }.filter { it.isNotBlank() }
            return com.aether.home.core.cards.AnswerCard(
                kind = com.aether.home.core.cards.CardKind.VISION,
                title = title,
                headline = r.note ?: if (r.cloud) "SambaNova Vision" else "Auf dem Gerät erkannt (ML Kit)",
                lines = lines.take(com.aether.home.core.cards.AnswerCard.MAX_LINES),
                actions = if (r.imageFile != null) listOf("Per WhatsApp senden" to "schick das bild per whatsapp") else emptyList(),
                durationMs = (15_000L + lines.size * 3_000L).coerceAtMost(60_000L),
                imagePath = r.imageFile?.path,
            )
        }

        private const val TAG = "AetherVision"
        const val MAX_EDGE = 1024
        const val JPEG_QUALITY = 80
    }
}
