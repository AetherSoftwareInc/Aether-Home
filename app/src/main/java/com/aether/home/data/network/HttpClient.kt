package com.aether.home.data.network

import com.aether.home.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.coroutines.cancellation.CancellationException

enum class NetworkError { OFFLINE, TIMEOUT, HTTP, SECURITY, PARSE, UNKNOWN }

fun NetworkError.userMessage(): String = when (this) {
    NetworkError.OFFLINE -> "Keine Internetverbindung"
    NetworkError.TIMEOUT -> "Der Server antwortet nicht (Zeitüberschreitung)"
    NetworkError.HTTP -> "Der Dienst ist gerade nicht erreichbar"
    NetworkError.SECURITY -> "Sichere Verbindung fehlgeschlagen"
    NetworkError.PARSE -> "Antwort konnte nicht gelesen werden"
    NetworkError.UNKNOWN -> "Unbekannter Netzwerkfehler"
}

sealed interface NetResult<out T> {
    data class Ok<T>(val value: T) : NetResult<T>
    data class Err(val error: NetworkError, val detail: String? = null) : NetResult<Nothing>
}

/** Zustand eines Online-Inhalts inkl. zuletzt erfolgreich geladener Daten (Offline-Fallback). */
data class RemoteData<T>(
    val data: T? = null,
    val fetchedAtMs: Long = 0L,
    val loading: Boolean = false,
    val error: NetworkError? = null,
)

/**
 * Schlanker HTTP-Client auf Basis von HttpURLConnection (kein OkHttp/Retrofit nötig).
 * Nur HTTPS (Cleartext ist ab targetSdk 28 ohnehin gesperrt), kurze Timeouts,
 * sauber typisierte Fehler statt Exceptions in der UI. Kein Tracking: keine IDs, keine Cookies.
 */
class HttpClient(private val userAgent: String = "AetherHome/${BuildConfig.VERSION_NAME} (Android)") {

    suspend fun getText(url: String, timeoutMs: Int = 8_000, headers: Map<String, String> = emptyMap()): NetResult<String> =
        withContext(Dispatchers.IO) {
            if (!isAllowed(url, allowLocalHttp = false)) return@withContext NetResult.Err(NetworkError.SECURITY, "Nur HTTPS erlaubt")
            request(url, timeoutMs, headers = headers) { conn -> conn.inputStream.bufferedReader().use { it.readLimited(MAX_TEXT) } }
        }

    data class Response(val code: Int, val body: String)

    /**
     * Allgemeine Anfrage für Konnektoren (Smart Home, Store). HTTP-Fehlercodes werden NICHT als
     * Exception, sondern als [Response] mit Code geliefert, damit der Konnektor sie erklären kann.
     * @param allowLocalHttp unverschlüsseltes http nur zu Heimnetz-Adressen (192.168.x.x, *.local …)
     */
    suspend fun send(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        contentType: String = "application/json",
        allowLocalHttp: Boolean = false,
        timeoutMs: Int = 8_000,
    ): NetResult<Response> = withContext(Dispatchers.IO) {
        if (!isAllowed(url, allowLocalHttp)) {
            return@withContext NetResult.Err(NetworkError.SECURITY, "Unverschlüsseltes http ist nur im Heimnetz erlaubt")
        }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method.uppercase()
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false // Weiterleitungen könnten Zugangsdaten an fremde Hosts schicken
                useCaches = false
                setRequestProperty("User-Agent", userAgent)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", contentType)
                    outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readLimited(MAX_TEXT) }.orEmpty()
            NetResult.Ok(Response(code, text))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NetResult.Err(classify(e), e.message)
        } finally {
            conn?.disconnect()
        }
    }

    /** Lädt atomar herunter (.part-Datei, dann umbenennen) und meldet den Fortschritt 0..1. */
    suspend fun download(url: String, target: File, onProgress: (Float) -> Unit): NetResult<File> =
        withContext(Dispatchers.IO) {
            if (!isAllowed(url, allowLocalHttp = false)) return@withContext NetResult.Err(NetworkError.SECURITY, "Nur HTTPS erlaubt")
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, target.name + ".part")
            val result = request(url, timeoutMs = 30_000) { conn ->
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            done += read
                            if (total > 0) onProgress(done.toFloat() / total)
                        }
                    }
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) throw IOException("Umbenennen fehlgeschlagen")
                target
            }
            if (result is NetResult.Err) tmp.delete()
            result
        }

    private inline fun <T> request(
        url: String,
        timeoutMs: Int,
        headers: Map<String, String> = emptyMap(),
        read: (HttpURLConnection) -> T,
    ): NetResult<T> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", userAgent)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code !in 200..299) NetResult.Err(NetworkError.HTTP, "HTTP $code") else NetResult.Ok(read(conn))
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            NetResult.Err(NetworkError.OFFLINE, e.message)
        } catch (e: ConnectException) {
            NetResult.Err(NetworkError.OFFLINE, e.message)
        } catch (e: SocketTimeoutException) {
            NetResult.Err(NetworkError.TIMEOUT, e.message)
        } catch (e: SSLException) {
            NetResult.Err(NetworkError.SECURITY, e.message)
        } catch (e: IOException) {
            NetResult.Err(NetworkError.UNKNOWN, e.message)
        } catch (e: RuntimeException) {
            NetResult.Err(NetworkError.UNKNOWN, e.message)
        } finally {
            conn?.disconnect()
        }
    }

    private fun classify(e: Exception): NetworkError = when (e) {
        is UnknownHostException, is ConnectException -> NetworkError.OFFLINE
        is SocketTimeoutException -> NetworkError.TIMEOUT
        is SSLException -> NetworkError.SECURITY
        else -> NetworkError.UNKNOWN
    }

    companion object {
        private const val MAX_TEXT = 2 * 1024 * 1024

        private fun java.io.Reader.readLimited(max: Int): String {
            val sb = StringBuilder()
            val buf = CharArray(8 * 1024)
            while (sb.length < max) {
                val n = read(buf)
                if (n < 0) break
                sb.appendRange(buf, 0, n)
            }
            return sb.toString()
        }

        /** https immer; http nur, wenn erlaubt UND das Ziel im Heimnetz liegt. */
        fun isAllowed(url: String, allowLocalHttp: Boolean): Boolean {
            val u = runCatching { URL(url) }.getOrNull() ?: return false
            return when (u.protocol.lowercase()) {
                "https" -> true
                "http" -> allowLocalHttp && isLocalAddress(u.host)
                else -> false
            }
        }

        fun isLocalAddress(host: String): Boolean {
            val h = host.lowercase().trim('[', ']')
            if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa") || h.endsWith(".fritz.box")) return true
            val parts = h.split('.').mapNotNull { it.toIntOrNull() }
            if (parts.size == 4) {
                val (a, b) = parts
                return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254) || (a == 100 && b in 64..127)
            }
            return h.startsWith("fd") || h.startsWith("fe80") || h == "::1"
        }
    }
}
