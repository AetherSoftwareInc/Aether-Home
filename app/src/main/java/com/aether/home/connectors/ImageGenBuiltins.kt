package com.aether.home.connectors

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.aether.home.BuildConfig
import com.aether.home.ai.CloudLlm
import com.aether.home.core.cards.AnswerCard
import com.aether.home.core.cards.CardKind
import com.aether.home.core.cloud.CloudMessage
import com.aether.home.core.imagegen.ImageFormat
import com.aether.home.core.imagegen.ImageGen
import com.aether.home.core.imagegen.ImageProvider
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.media.FileShare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * Bildgenerator-Konnektor: Pollinations.ai (kostenlos, ohne Key) oder Hugging Face FLUX.1-schnell.
 * Die Rechenarbeit passiert in der Cloud; auf dem Gerät landet nur das fertige JPEG in filesDir/images/generated.
 */
class ImageGenBuiltins(
    private val context: Context,
    private val cloud: CloudLlm,
    private val files: FileShare,
    private val connectivity: ConnectivityMonitor,
) {
    companion object {
        val SUPPORTED = setOf("image.generate", "image.again", "image.show")
        private const val TAG = "AetherImageGen"
        private const val MAX_BYTES = 12 * 1024 * 1024
        private const val MAX_EDGE = 1600
    }

    private val dir get() = File(context.filesDir, "images/generated").apply { mkdirs() }
    private val lastPromptFile get() = File(dir, "last_prompt.txt")
    private val lock = Mutex()

    suspend fun run(name: String, call: ActionCall): ActionResult? = when (name) {
        "image.generate" -> generate(call, call.arg("prompt"))
        "image.again" -> {
            val last = runCatching { lastPromptFile.readText() }.getOrNull().orEmpty()
            if (last.isBlank()) ActionResult.Failed("Ich habe noch kein Bild erstellt. Sag zum Beispiel „Erstelle ein Bild von einem Leuchtturm“.")
            else generate(call, last)
        }
        "image.show" -> show()
        else -> null
    }

    /** Alle gespeicherten Bilder, neueste zuerst. */
    fun images(): List<File> = dir.listFiles { f -> f.name.endsWith(".jpg") }?.sortedByDescending { it.lastModified() }.orEmpty()

    private fun show(): ActionResult {
        val all = images()
        val latest = all.firstOrNull() ?: return ActionResult.Failed("Es gibt noch keine erstellten Bilder.")
        files.setRecentImage(latest)
        val prompt = runCatching { lastPromptFile.readText() }.getOrNull().orEmpty()
        return ActionResult.Done(
            if (all.size == 1) "Hier ist dein letztes Bild." else "Hier ist dein neuestes von ${all.size} Bildern.",
            card = card(latest, prompt.ifBlank { latest.nameWithoutExtension }, "Gespeichert in Aether"),
        )
    }

    private suspend fun generate(call: ActionCall, rawPrompt: String): ActionResult {
        val prompt = ImageGen.cleanPrompt(rawPrompt)
        if (prompt.length < 2) return ActionResult.Failed("Was soll auf dem Bild zu sehen sein?")
        if (!connectivity.currentlyOnline()) return ActionResult.Failed("Zum Erstellen von Bildern brauche ich eine Internetverbindung.")
        val provider = ImageGen.provider(call.arg("setting.provider"))
        val token = call.arg("setting.hf_token").trim()
        if (provider == ImageProvider.HUGGINGFACE && token.isBlank()) {
            return ActionResult.NeedsSetup(call.connector.id, "Für Hugging Face brauche ich deinen Token – oder stell den Dienst auf Pollinations.ai (ohne Key).")
        }
        val format = ImageFormat.of(call.arg("setting.format"))
        return lock.withLock {
            runCatching { lastPromptFile.writeText(prompt) }
            // Prompt per SambaNova ins Englische (bessere Bilder) – nur, wenn die Cloud gerade erlaubt ist.
            val english = if (call.arg("setting.enhance") != "false" && cloud.cloudAllowed()) {
                cloud.complete(listOf(CloudMessage("user", ImageGen.enhanceInstruction(prompt))), maxTokens = 120, timeoutMs = 6_000)
                    ?.trim()?.trim('"', '„', '“')?.take(ImageGen.MAX_PROMPT)
            } else null
            val finalPrompt = ImageGen.withStyle(english ?: prompt, call.arg("setting.style"))
            val bytes = try {
                when (provider) {
                    ImageProvider.POLLINATIONS -> download(ImageGen.pollinationsUrl(finalPrompt, format), null, null)
                    ImageProvider.HUGGINGFACE -> download(ImageGen.huggingFaceUrl(), token, ImageGen.huggingFaceBody(finalPrompt, format))
                }
            } catch (e: GenException) {
                return@withLock ActionResult.Failed(e.message ?: "Das Bild konnte nicht erstellt werden.")
            }
            val file = withContext(Dispatchers.IO) { store(bytes, prompt) }
                ?: return@withLock ActionResult.Failed("Das Bild konnte nicht gespeichert werden.")
            files.setRecentImage(file)
            cleanup(call.arg("setting.keep").toIntOrNull() ?: 12)
            val source = if (provider == ImageProvider.POLLINATIONS) "Pollinations.ai" else "Hugging Face FLUX.1-schnell"
            ActionResult.Done("Hier ist dein Bild: $prompt.", card = card(file, prompt, source))
        }
    }

    private fun card(file: File, prompt: String, source: String) = AnswerCard(
        kind = CardKind.IMAGE,
        title = "Bildgenerator",
        headline = prompt.replaceFirstChar { it.uppercase() },
        lines = listOf(source),
        actions = listOf(
            "WhatsApp" to "schick das bild per whatsapp",
            "Messenger" to "schick das bild per messenger",
            "Neue Variante" to "noch eine variante",
        ),
        durationMs = 90_000,
        imagePath = file.path,
    )

    private class GenException(message: String) : IOException(message)

    /** GET (Pollinations) oder POST mit Token (Hugging Face); prüft, dass wirklich ein Bild zurückkommt. */
    private suspend fun download(url: String, token: String?, body: String?): ByteArray = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = if (body != null) "POST" else "GET"
                connectTimeout = 10_000
                readTimeout = 90_000 // Generieren dauert einige Sekunden
                instanceFollowRedirects = token == null // mit Token keine Weiterleitungen (Zugangsdaten schützen)
                useCaches = false
                setRequestProperty("User-Agent", "AetherHome/${BuildConfig.VERSION_NAME} (Android)")
                setRequestProperty("Accept", "image/jpeg,image/png,image/webp,*/*")
                if (token != null) setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText().take(300) }.orEmpty()
                Log.w(TAG, "HTTP $code: $err")
                throw GenException(
                    when (code) {
                        401, 403 -> "Der Hugging-Face-Token wurde abgelehnt. Prüfe ihn in den Konnektor-Einstellungen."
                        429 -> "Der Bilddienst ist gerade ausgelastet (Limit erreicht). Versuch es gleich noch einmal."
                        503 -> "Das Bildmodell startet gerade – bitte in einer halben Minute noch einmal."
                        else -> "Der Bilddienst hat einen Fehler gemeldet (HTTP $code)."
                    },
                )
            }
            if (!conn.url.protocol.equals("https", ignoreCase = true)) throw GenException("Unsichere Weiterleitung abgelehnt.")
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) throw GenException("Das Bild ist zu groß.")
                }
            }
            val bytes = out.toByteArray()
            if (!ImageGen.isImage(bytes)) throw GenException("Der Bilddienst hat kein Bild geliefert. Versuch es mit einer anderen Beschreibung.")
            bytes
        } catch (e: CancellationException) {
            throw e
        } catch (e: GenException) {
            throw e
        } catch (e: UnknownHostException) {
            throw GenException("Der Bilddienst ist nicht erreichbar – prüfe die Internetverbindung.")
        } catch (e: SocketTimeoutException) {
            throw GenException("Das Erstellen hat zu lange gedauert. Versuch es noch einmal.")
        } catch (e: Exception) {
            throw GenException("Das Bild konnte nicht geladen werden: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    /** Als JPEG speichern (max. 1600 px) – einheitlich teilbar und platzsparend. */
    private fun store(bytes: ByteArray, prompt: String): File? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@runCatching null
        val f = File(dir, ImageGen.fileName(prompt))
        try {
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        } finally {
            bmp.recycle()
        }
        f
    }.getOrNull()

    private fun cleanup(keep: Int) {
        images().drop(keep.coerceIn(1, ImageGen.MAX_IMAGES)).forEach { it.delete() }
    }
}
