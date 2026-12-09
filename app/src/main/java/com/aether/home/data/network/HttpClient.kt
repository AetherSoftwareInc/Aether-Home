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

    suspend fun getText(url: String, timeoutMs: Int = 8_000): NetResult<String> = withContext(Dispatchers.IO) {
        request(url, timeoutMs) { conn -> conn.inputStream.bufferedReader().use { it.readText() } }
    }

    /** Lädt atomar herunter (.part-Datei, dann umbenennen) und meldet den Fortschritt 0..1. */
    suspend fun download(url: String, target: File, onProgress: (Float) -> Unit): NetResult<File> =
        withContext(Dispatchers.IO) {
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

    private inline fun <T> request(url: String, timeoutMs: Int, read: (HttpURLConnection) -> T): NetResult<T> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", userAgent)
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
}
