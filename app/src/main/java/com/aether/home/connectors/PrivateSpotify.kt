package com.aether.home.connectors

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import com.aether.home.BuildConfig
import com.aether.home.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Spotify Web API für lokal provisionierte Geräte. Die OAuth-Freigabe bleibt im App-Speicher. */
class PrivateSpotify(
    private val context: Context,
    private val settings: SettingsRepository,
    /** Client-ID aus dem Spotify-Skill (eigene Spotify-Developer-App). Leer = nicht eingerichtet. */
    private val skillClientId: () -> String = { "" },
) {
    private val lock = Mutex()
    private val clientFile = File(context.noBackupFilesDir, "spotify-client-id")
    private val tokenFile = AtomicFile(File(context.noBackupFilesDir, "spotify-token"))
    private val random = SecureRandom()
    private var pending: Pending? = null
    private var access: Access? = null

    private data class Pending(val state: String, val verifier: String, val expiresAt: Long)
    private data class Access(val value: String, val expiresAt: Long)
    private data class Result(val status: Int, val json: JSONObject)
    private data class Hit(val type: String, val uri: String, val title: String)
    private class SpotifyFailure(message: String) : IOException(message)

    /** Eingerichtet: Client-ID im Spotify-Skill eingetragen (oder alte private Datei auf dem A13). */
    val enabled: Boolean get() = configuredClientId() != null

    /** Mit Client-ID und gespeicherter Freigabe. */
    val connected: Boolean get() = enabled && tokenFile.baseFile.isFile

    private fun configuredClientId(): String? {
        val valid = Regex("[a-f0-9]{32}")
        skillClientId().trim().lowercase().takeIf { it.matches(valid) }?.let { return it }
        // Ältere private Einrichtung (A13): Datei bleibt gültig, auch im öffentlichen Build.
        if (!clientFile.isFile) return null
        return runCatching { clientFile.readText().trim() }.getOrNull()?.takeIf { it.matches(valid) }
    }

    private fun clientId(): String = configuredClientId()
        ?: throw SpotifyFailure(SETUP_HINT)

    suspend fun beginConnection(): String = operation {
        val request = Pending(randomString(), randomString(), SystemClock.elapsedRealtime() + 300_000)
        val challenge = encode(MessageDigest.getInstance("SHA-256").digest(request.verifier.toByteArray()))
        val uri = Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", clientId())
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("state", request.state)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("scope", "user-read-playback-state user-modify-playback-state playlist-read-private")
            .build()
        withContext(Dispatchers.Main) {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        pending = request
        "Gib die Verbindung bei Spotify frei."
    }

    suspend fun finishConnection(callback: Uri): String? {
        if (!enabled) return null
        return locked {
            val request = pending ?: return@locked null
            if (request.state != callback.getQueryParameter("state") || SystemClock.elapsedRealtime() >= request.expiresAt) {
                return@locked "Diese Spotify-Anmeldung ist ungültig oder abgelaufen. Sag „Spotify verbinden“."
            }
            pending = null
            val code = callback.getQueryParameter("code")
                ?: return@locked "Spotify wurde nicht verbunden."
            safe {
                checkCloudAllowed()
                exchange(
                    "grant_type" to "authorization_code", "code" to code,
                    "redirect_uri" to REDIRECT, "code_verifier" to request.verifier,
                )
                "Spotify ist verbunden."
            }
        }
    }

    suspend fun disconnect(): String = locked {
        pending = null
        access = null
        tokenFile.delete()
        "Spotify ist auf diesem Gerät getrennt."
    }

    suspend fun play(query: String, playlist: Boolean): ActionResult = locked {
        try {
            checkCloudAllowed()
            val device = playbackDevice()
            val hit = search(query, playlist)
                ?: return@locked ActionResult.Failed("Spotify hat für „$query“ nichts Passendes gefunden.")
            val body = JSONObject().apply {
                if (hit.type == "track") put("uris", JSONArray().put(hit.uri))
                else put("context_uri", hit.uri)
            }
            val result = api("/me/player/play?device_id=${Uri.encode(device)}", "PUT", body.toString())
            if (result.status != 204) throw statusFailure(result.status)
            ActionResult.Done("Okay, ich spiele „${hit.title}“ auf Spotify.")
        } catch (e: SpotifyFailure) {
            ActionResult.Failed(e.message.orEmpty())
        } catch (_: IOException) {
            ActionResult.Failed("Spotify ist gerade nicht erreichbar.")
        } catch (_: org.json.JSONException) {
            ActionResult.Failed("Spotify hat eine unerwartete Antwort geliefert.")
        } catch (_: java.security.GeneralSecurityException) {
            ActionResult.Failed("Die Spotify-Freigabe konnte nicht gelesen werden. Sag „Spotify verbinden“.")
        }
    }

    private fun playbackDevice(): String {
        val result = api("/me/player/devices")
        if (result.status != 200) throw statusFailure(result.status)
        val phones = result.json.optJSONArray("devices").objects()
            .filter { it.optString("type").equals("smartphone", true) && !it.optBoolean("is_restricted") && it.optString("id").isNotBlank() }
        val names = listOfNotNull(Build.MODEL, Settings.Global.getString(context.contentResolver, "device_name"))
        val phone = phones.singleOrNull { phone -> names.any { it.equals(phone.optString("name"), true) } }
            ?: throw SpotifyFailure("Öffne Spotify auf diesem Handy und starte dort kurz eine Wiedergabe.")
        return phone.getString("id")
    }

    private fun search(query: String, playlist: Boolean): Hit? {
        val types = if (playlist) listOf("playlist") else listOf("track", "artist", "album")
        val normalized = query.trim()
        if (playlist) {
            var offset = 0
            while (true) {
                val own = api("/me/playlists?limit=50&offset=$offset")
                if (own.status != 200) break
                val items = own.json.optJSONArray("items").objects()
                items.firstOrNull { it.optString("name").equals(normalized, true) }
                    ?.let { hit("playlist", it) }?.let { return it }
                if (items.isEmpty() || own.json.isNull("next")) break
                offset += items.size
            }
        }
        val result = api("/search?q=${Uri.encode(normalized)}&type=${types.joinToString(",")}&limit=5")
        if (result.status != 200) throw statusFailure(result.status)
        val hits = types.flatMap { type ->
            result.json.optJSONObject(type + "s")?.optJSONArray("items").objects().mapNotNull { hit(type, it) }
        }
        return hits.firstOrNull { it.title.equals(normalized, true) }
            ?: hits.firstOrNull { it.title.contains(normalized, true) }
            ?: hits.firstOrNull()
    }

    private fun hit(type: String, item: JSONObject): Hit? {
        val uri = item.optString("uri")
        val title = item.optString("name")
        return if (uri.startsWith("spotify:$type:") && title.isNotBlank()) Hit(type, uri, title) else null
    }

    private fun api(path: String, method: String = "GET", body: String? = null): Result {
        val url = "https://api.spotify.com/v1$path"
        val first = request(url, method, body, accessToken(), "application/json")
        if (first.status != 401) return first
        access = null
        return request(url, method, body, accessToken(), "application/json")
    }

    private fun accessToken(): String {
        access?.takeIf { it.expiresAt > SystemClock.elapsedRealtime() }?.let { return it.value }
        if (!tokenFile.baseFile.isFile) throw SpotifyFailure("Spotify ist noch nicht verbunden. Sag „Spotify verbinden“.")
        val result = exchange("grant_type" to "refresh_token", "refresh_token" to readRefreshToken())
        return result.value
    }

    private fun exchange(vararg fields: Pair<String, String>): Access {
        val form = (fields.toList() + ("client_id" to clientId())).joinToString("&") { (k, v) -> "$k=${Uri.encode(v)}" }
        val response = request("https://accounts.spotify.com/api/token", "POST", form, null, "application/x-www-form-urlencoded")
        if (response.status != 200) {
            if (response.status == 400 && response.json.optString("error") == "invalid_grant") {
                access = null
                tokenFile.delete()
                throw SpotifyFailure("Die Spotify-Freigabe ist abgelaufen. Sag „Spotify verbinden“.")
            }
            throw statusFailure(response.status)
        }
        val value = response.json.getString("access_token")
        val validFor = response.json.getLong("expires_in")
        response.json.optString("refresh_token").takeIf { it.isNotBlank() }?.let(::writeRefreshToken)
        return Access(value, SystemClock.elapsedRealtime() + (validFor - 30).coerceAtLeast(0) * 1_000).also { access = it }
    }

    private fun request(url: String, method: String, body: String?, bearer: String?, contentType: String): Result {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5_000
            readTimeout = 7_000
            instanceFollowRedirects = false
            bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", contentType)
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status == 204) return Result(status, JSONObject())
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = if (status in 200..299) JSONObject(raw)
                else runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
            return Result(status, json)
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun checkCloudAllowed() {
        val settings = settings.current()
        if (settings.privacyMode || settings.guestMode) throw SpotifyFailure("Die persönliche Spotify-Verbindung ist in diesem Modus gesperrt.")
    }

    private fun statusFailure(status: Int) = SpotifyFailure(when (status) {
        401, 403 -> "Spotify hat den Zugriff verweigert. Prüfe Premium und die Freigabe über „Spotify verbinden“."
        404 -> "Spotify hat auf diesem Handy kein verfügbares Wiedergabegerät gefunden."
        429 -> "Spotify begrenzt gerade Anfragen. Versuch es gleich noch einmal."
        else -> "Spotify konnte die Anfrage nicht ausführen (HTTP $status)."
    })

    private suspend fun operation(action: suspend () -> String): String = locked {
        safe {
            checkCloudAllowed()
            action()
        }
    }

    private suspend fun <T> locked(action: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock { action() }
    }

    private suspend fun safe(action: suspend () -> String): String = try {
        action()
    } catch (e: SpotifyFailure) {
        e.message.orEmpty()
    } catch (_: ActivityNotFoundException) {
        "Für die Spotify-Anmeldung fehlt ein Browser."
    } catch (_: IOException) {
        "Spotify ist gerade nicht erreichbar."
    } catch (_: org.json.JSONException) {
        "Spotify hat eine unerwartete Antwort geliefert."
    } catch (_: java.security.GeneralSecurityException) {
        "Die Spotify-Freigabe konnte nicht gespeichert werden."
    }

    private fun randomString() = encode(ByteArray(32).also(random::nextBytes))

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE)

    private fun tokenKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
        }.generateKey()
    }

    private fun writeRefreshToken(token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, tokenKey()) }
        val bytes = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val out = tokenFile.startWrite()
        try {
            out.write(bytes)
            tokenFile.finishWrite(out)
        } catch (e: IOException) {
            tokenFile.failWrite(out)
            throw e
        }
    }

    private fun readRefreshToken(): String {
        val bytes = tokenFile.readFully()
        if (bytes.size <= 12) throw SpotifyFailure("Die Spotify-Freigabe ist beschädigt. Sag „Spotify verbinden“.")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, tokenKey(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        }
        return cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList()
        else (0 until length()).mapNotNull(::optJSONObject)

    companion object {
        const val REDIRECT = "aetherhome-spotify://callback"
        const val SETUP_HINT = "Trag zuerst im Skill „Spotify & Webradio“ die Client-ID deiner Spotify-Developer-App ein. " +
            "Als Redirect-URI muss dort $REDIRECT stehen. Danach sag „Verbinde mein Spotify“."
        private const val KEY_ALIAS = "aether.spotify.refresh"
    }
}
