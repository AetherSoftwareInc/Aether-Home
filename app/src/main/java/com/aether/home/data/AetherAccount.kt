package com.aether.home.data

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.aether.home.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class AccountDevice(val id: String, val name: String, val isLocal: Boolean)
internal data class AccountOverview(val signedIn: Boolean, val devices: List<AccountDevice> = emptyList())
internal class AccountError(message: String) : Exception(message)

internal class AetherAccount(context: Context, private val settings: SettingsRepository) {
    private val lock = Mutex()
    private val storage = AtomicFile(File(context.noBackupFilesDir, "aether-account"))
    private val prefs = context.getSharedPreferences("aether-device", Context.MODE_PRIVATE)
    private val deviceId by lazy {
        prefs.getString("id", null) ?: UUID.randomUUID().toString().replace("-", "").also {
            check(prefs.edit().putString("id", it).commit())
        }
    }

    val hasLocalSession: Boolean get() = storage.baseFile.exists()
    val configured: Boolean get() = BuildConfig.AETHER_PUBLISHABLE_KEY.isNotBlank()

    suspend fun overview(): AccountOverview = operation {
        val session = session() ?: return@operation AccountOverview(false)
        val uid = Uri.encode(session.getJSONObject("user").getString("id"))
        val row = JSONObject().put("user_id", session.getJSONObject("user").getString("id"))
            .put("id", deviceId).put("pc", false).put("seen", System.currentTimeMillis())
            .put("name", if (settings.current().deviceMode?.name == "STATIONARY") "Aether Home · Dashboard" else "Aether Home · Handy")
            .put("loc", JSONObject().put("app", "home").put("version", BuildConfig.VERSION_NAME).put("installed", JSONArray()))
        request("/rest/v1/aether_dev?on_conflict=user_id,id", "POST", JSONArray().put(row).toString(), token(session), preference = "resolution=merge-duplicates")
        val devices = JSONArray(request("/rest/v1/aether_dev?select=id,name&user_id=eq.$uid&order=seen.desc", bearer = token(session)))
        AccountOverview(true, (0 until devices.length()).mapNotNull { i ->
            devices.optJSONObject(i)?.let { val id = it.getString("id"); AccountDevice(id, it.optString("name", "Gerät"), id == deviceId) }
        })
    }

    suspend fun login(email: String, password: String, signUp: Boolean): Boolean = operation {
        val path = if (signUp) "/auth/v1/signup" else "/auth/v1/token?grant_type=password"
        val body = JSONObject().put("email", email.trim()).put("password", password)
        val response = JSONObject(request(path, "POST", body.toString()))
        if (signUp && response.optString("access_token").isBlank()) return@operation false
        saveSession(response)
        true
    }

    suspend fun recover(email: String) = operation {
        request("/auth/v1/recover", "POST", JSONObject().put("email", email.trim()).toString())
        Unit
    }

    suspend fun logout() = operation {
        try {
            session()?.let { request("/auth/v1/logout", "POST", bearer = token(it)) }
        } finally {
            storage.delete()
            setSyncEnabled(false)
        }
        Unit
    }

    suspend fun removeDevice(id: String) = operation {
        if (id == deviceId || !id.matches(Regex("[a-zA-Z0-9_-]{1,80}"))) throw AccountError("Dieses Gerät kann hier nicht entfernt werden.")
        val session = session() ?: throw AccountError("Bitte erneut anmelden.")
        val uid = Uri.encode(session.getJSONObject("user").getString("id"))
        request("/rest/v1/aether_dev?user_id=eq.$uid&id=eq.${Uri.encode(id)}", "DELETE", bearer = token(session))
        Unit
    }

    val syncEnabled: Boolean get() = prefs.getBoolean("sync", false)

    fun setSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("sync", enabled).apply()
    }

    suspend fun syncSettings() = operation {
        if (!syncEnabled) return@operation
        val session = session() ?: return@operation
        val uid = session.getJSONObject("user").getString("id")
        val key = "aether_home"
        val remote = JSONArray(request("/rest/v1/aether_kv?select=v,ts&user_id=eq.${Uri.encode(uid)}&k=eq.$key&limit=1",
            bearer = token(session))).optJSONObject(0)
        val local = settings.accountPreferences()
        val remoteTime = remote?.optLong("ts") ?: 0L
        val values = remote?.optJSONObject("v")
        if (values != null && remoteTime > local.timestamp) {
            if (remoteTime > System.currentTimeMillis() + 300_000) throw AccountError("Die Uhrzeit der synchronisierten Einstellungen ist ungültig.")
            settings.applyAccountPreferences(SettingsRepository.AccountPreferences(
                values.optBoolean("speakReplies", local.speakReplies),
                values.optInt("wakeSensitivity", local.sensitivity), remoteTime,
            ))
        } else if (remote == null || local.timestamp > remoteTime) {
            val value = JSONObject().put("speakReplies", local.speakReplies).put("wakeSensitivity", local.sensitivity)
            val row = JSONObject().put("user_id", uid).put("k", key).put("v", value)
                .put("ts", local.timestamp.takeIf { it > 0 } ?: System.currentTimeMillis())
            if (remote == null) {
                request("/rest/v1/aether_kv?on_conflict=user_id,k", "POST", JSONArray().put(row).toString(),
                    token(session), preference = "resolution=ignore-duplicates")
            } else {
                val change = JSONObject().put("v", value).put("ts", local.timestamp)
                request("/rest/v1/aether_kv?user_id=eq.${Uri.encode(uid)}&k=eq.$key&ts=lt.${local.timestamp}",
                    "PATCH", change.toString(), token(session))
            }
        }
    }

    suspend fun profile(): Pair<String, String> = operation {
        val session = session() ?: throw AccountError("Bitte zuerst anmelden.")
        val uid = Uri.encode(session.getJSONObject("user").getString("id"))
        val row = JSONArray(request("/rest/v1/aether_profile?select=name,avatar&user_id=eq.$uid&limit=1",
            bearer = token(session))).optJSONObject(0)
        row?.optString("name").orEmpty() to row?.optString("avatar").orEmpty()
    }

    suspend fun saveProfile(name: String, avatar: String) = operation {
        val session = session() ?: throw AccountError("Bitte zuerst anmelden.")
        val cleanName = name.trim().take(40).ifBlank { throw AccountError("Bitte gib einen Profilnamen ein.") }
        val row = JSONObject().put("user_id", session.getJSONObject("user").getString("id"))
            .put("name", cleanName).put("avatar", avatar.trim().take(16))
        request("/rest/v1/aether_profile?on_conflict=user_id", "POST", JSONArray().put(row).toString(),
            token(session), preference = "resolution=merge-duplicates")
        Unit
    }

    suspend fun inbox(): List<String> = operation {
        val session = session() ?: return@operation emptyList()
        val uid = Uri.encode(session.getJSONObject("user").getString("id"))
        val since = System.currentTimeMillis() - 7 * 86_400_000L
        val rows = JSONArray(request("/rest/v1/aether_msg?select=title&user_id=eq.$uid&to_id=in.($deviceId,all)&t=gt.$since&order=t.desc&limit=20", bearer = token(session)))
        titles(rows)
    }

    suspend fun news(): List<String> = operation {
        titles(JSONArray(request("/rest/v1/aether_news?select=title&order=pinned.desc,ts.desc&limit=20")))
    }

    suspend fun feedback(text: String) = operation {
        val session = session() ?: throw AccountError("Bitte zuerst anmelden.")
        if (text.trim().length < 5) throw AccountError("Bitte beschreibe dein Feedback genauer.")
        val row = JSONObject().put("user_id", session.getJSONObject("user").getString("id"))
            .put("app_id", "aether-home").put("kind", "idea").put("text", text.trim().take(2000))
            .put("version", BuildConfig.VERSION_NAME).put("store_version", "").put("os", "android")
            .put("ts", System.currentTimeMillis())
        request("/rest/v1/aether_feedback", "POST", JSONArray().put(row).toString(), token(session))
        Unit
    }

    private fun titles(rows: JSONArray): List<String> = (0 until rows.length()).mapNotNull { i ->
        rows.optJSONObject(i)?.optString("title")?.takeIf { it.isNotBlank() }?.take(240)
    }

    private fun session(): JSONObject? {
        if (!storage.baseFile.exists()) return null
        val bytes = storage.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val saved = JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8))
        if (saved.getLong("local_expiry") > System.currentTimeMillis() + 60_000) return saved
        val body = JSONObject().put("refresh_token", saved.getString("refresh_token"))
        return JSONObject(request("/auth/v1/token?grant_type=refresh_token", "POST", body.toString())).also(::saveSession)
    }

    private fun saveSession(session: JSONObject) {
        token(session)
        session.getString("refresh_token")
        session.getJSONObject("user").getString("id")
        session.put("local_expiry", System.currentTimeMillis() + session.optLong("expires_in", 3600) * 1000)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = cipher.iv + cipher.doFinal(session.toString().toByteArray(Charsets.UTF_8))
        val output = storage.startWrite()
        try {
            output.write(bytes)
            storage.finishWrite(output)
        } catch (e: Exception) {
            storage.failWrite(output)
            throw e
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private fun token(session: JSONObject) = session.getString("access_token")

    private fun request(path: String, method: String = "GET", body: String? = null, bearer: String? = null, preference: String? = null): String {
        if (!configured) throw AccountError("Das AETHER-Konto ist in diesem Build noch nicht eingerichtet.")
        val connection = (URL("https://iivxbprcvjinorickucu.supabase.co$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 7000
            readTimeout = 10000
            instanceFollowRedirects = false
            setRequestProperty("apikey", BuildConfig.AETHER_PUBLISHABLE_KEY)
            bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
            preference?.let { setRequestProperty("Prefer", it) }
            if (body != null) {
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) {
                val error = connection.errorStream?.bufferedReader()?.use { it.readText().take(4096) }
                val code = runCatching { JSONObject(error.orEmpty()).optString("error_code") }.getOrNull()
                throw AccountError(when {
                    code == "email_not_confirmed" -> "Bitte bestätige zuerst deine E-Mail-Adresse."
                    code == "invalid_credentials" -> "E-Mail-Adresse oder Passwort ist falsch."
                    status == 429 -> "Zu viele Versuche. Bitte warte kurz."
                    status == 401 || status == 403 -> "Anmeldung oder Freigabe wurde abgelehnt."
                    else -> "Der Kontodienst konnte die Anfrage nicht ausführen."
                })
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun <T> operation(action: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: AccountError) { throw e }
            catch (_: Exception) { throw AccountError("Kontodienst oder gespeicherte Sitzung derzeit nicht verfügbar.") }
        }
    }

    private companion object { const val KEY = "aether.home.account.v1" }
}
