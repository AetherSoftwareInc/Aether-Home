package com.aether.home.presence

import android.content.Context
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * „Ist eine Person im Bild?“ – lokal mit EfficientDet-Lite0 (COCO, Klasse 0 = Person), ca. 4,6 MB, einmalig geladen
 * und per SHA-256 geprüft. Eingabe ist nur der Helligkeitskanal (Y) des Analysebilds; nichts wird gespeichert oder gesendet.
 * Kein Erkennen, WER es ist – nur, ob jemand da ist.
 */
class PersonDetector(private val context: Context, private val http: HttpClient) {
    companion object {
        const val MODEL_URL = "https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/1/efficientdet_lite0.tflite"
        private const val MODEL_SHA256 = "0720bf247bd76e6594ea28fa9c6f7c5242be774818997dbbeffc4da460c723bb"
        private const val SIZE = 320
        /** Ab dieser Wahrscheinlichkeit gilt „Person“ (Test: Gesicht nah ≈ 0,6, Person im Raum ≈ 0,8–0,9, Obst ≈ 0,05–0,2). */
        private const val THRESHOLD = 0.45f
        /** Mittlere Helligkeit darunter = zu dunkel, Ergebnis „unsicher“. */
        private const val DARK_LUMA = 22
    }

    private val file = File(context.noBackupFilesDir, "person_detector.tflite")
    @Volatile private var interpreter: Interpreter? = null
    private val input = ByteBuffer.allocateDirect(SIZE * SIZE * 3).order(ByteOrder.nativeOrder())

    val ready: Boolean get() = file.isFile

    /** Lädt das Modell, falls nötig. null = bereit, sonst Fehlertext. */
    suspend fun ensureModel(): String? = withContext(Dispatchers.IO) {
        if (file.isFile) return@withContext null
        val tmp = File(context.cacheDir, "person_detector.download")
        when (val r = http.download(MODEL_URL, tmp) { }) {
            is NetResult.Err -> "Personenerkennung: Modell konnte nicht geladen werden (${r.error.userMessage()})."
            is NetResult.Ok -> {
                val sha = MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
                if (sha != MODEL_SHA256) { tmp.delete(); "Personenerkennung: Modell-Prüfsumme stimmt nicht." }
                else if (!tmp.renameTo(file)) { tmp.delete(); "Personenerkennung: Modell konnte nicht gespeichert werden." }
                else null
            }
        }
    }

    /**
     * Prüft ein Y-Bild (Helligkeitskanal). true = Person, false = keine, null = unsicher (dunkel/Fehler).
     * [rotation] ist die Bilddrehung in Grad (0/90/180/270), damit Personen aufrecht ankommen.
     */
    @Synchronized
    fun detect(luma: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int, rotation: Int): Boolean? {
        if (!ready) return null
        val itp = interpreter ?: runCatching { Interpreter(file, Interpreter.Options().setNumThreads(2)) }.getOrNull()?.also { interpreter = it }
            ?: return null
        var sum = 0L
        input.rewind()
        for (y in 0 until SIZE) {
            for (x in 0 until SIZE) {
                // Zielpixel (x, y) im aufrechten Bild → Quellpixel im gedrehten Kamerabild.
                val (sx, sy) = when (rotation) {
                    90 -> (y * width / SIZE) to ((SIZE - 1 - x) * height / SIZE)
                    180 -> ((SIZE - 1 - x) * width / SIZE) to ((SIZE - 1 - y) * height / SIZE)
                    270 -> ((SIZE - 1 - y) * width / SIZE) to (x * height / SIZE)
                    else -> (x * width / SIZE) to (y * height / SIZE)
                }
                val i = sy.coerceIn(0, height - 1) * rowStride + sx.coerceIn(0, width - 1) * pixelStride
                val v: Byte = if (i in luma.indices) luma[i] else 0
                sum += v.toInt() and 0xFF
                input.put(v); input.put(v); input.put(v)
            }
        }
        if (sum / (SIZE * SIZE) < DARK_LUMA) return null
        return runCatching {
            input.rewind()
            // Ausgaben: Scores [1, N, 90] und Boxen [1, N, 4] – Reihenfolge je nach Modell, darum über die Form wählen.
            val outputs = HashMap<Int, Any>()
            var scoreIndex = -1
            var anchors = 0
            for (k in 0 until itp.outputTensorCount) {
                val shape = itp.getOutputTensor(k).shape()
                val buf = Array(shape[0]) { Array(shape[1]) { FloatArray(shape[2]) } }
                outputs[k] = buf
                if (shape[2] > 4) { scoreIndex = k; anchors = shape[1] }
            }
            itp.runForMultipleInputsOutputs(arrayOf<Any>(input), outputs)
            @Suppress("UNCHECKED_CAST")
            val scores = (outputs[scoreIndex] as Array<Array<FloatArray>>)[0]
            var best = 0f
            for (a in 0 until anchors) if (scores[a][0] > best) best = scores[a][0]
            best >= THRESHOLD
        }.getOrNull()
    }

    fun close() {
        interpreter?.close()
        interpreter = null
    }
}
