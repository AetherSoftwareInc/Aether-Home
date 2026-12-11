package com.aether.home.connectors

import com.aether.home.core.media.SongId
import com.aether.home.core.school.WebUntis
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Skills mit eigenem Konto: WebUntis-Stundenplan und Musikerkennung (AudD).
 * Zugangsdaten kommen verschlüsselt aus den Skill-Einstellungen und werden nur für die jeweilige Anfrage gelesen.
 */
class SkillBuiltins(
    private val http: HttpClient,
    private val connectors: () -> ConnectorRepository,
    /** Nimmt n Sekunden WAV vom Mikro auf (null = gesperrt/belegt). */
    private val recordWav: suspend (Int) -> ByteArray?,
    /** Privatsphäre- oder Gastmodus aktiv. */
    private val locked: suspend () -> Boolean,
) {
    companion object {
        const val WEBUNTIS_ID = "aether.webuntis"
        const val SONGID_ID = "aether.songid"
        val SUPPORTED = setOf("school.timetable", "school.materials", "music.recognize")
        private const val CACHE_MS = 30 * 60_000L
    }

    suspend fun run(name: String, call: ActionCall): ActionResult? = when (name) {
        "school.timetable" -> school(call, materials = false)
        "school.materials" -> school(call, materials = true)
        "music.recognize" -> ActionResult.Done(recognize())
        else -> null
    }

    // ───────────── WebUntis ─────────────

    private val schoolLock = Mutex()
    private var cache: Triple<String, Long, List<WebUntis.Lesson>>? = null

    private suspend fun school(call: ActionCall, materials: Boolean): ActionResult {
        if (locked()) return ActionResult.Failed("Im Privatsphäre- oder Gastmodus rufe ich den Stundenplan nicht ab.")
        val target = WebUntis.target(call.arg("setting.server"), call.arg("setting.school"))
        val user = call.arg("setting.username").trim()
        val password = call.arg("setting.password")
        if (target == null || user.isEmpty() || password.isEmpty()) {
            return ActionResult.NeedsSetup(WEBUNTIS_ID, "Trag im Skill „WebUntis“ Server, Schule, Benutzername und Passwort ein.")
        }
        val input = call.arg("_input")
        val now = LocalDateTime.now()
        val day = WebUntis.dayFor(input, now)
        val lessons = try {
            lessons(target, user, password, day)
        } catch (e: WebUntis.Failure) {
            return ActionResult.Failed(e.message.orEmpty())
        }
        val wantsMaterials = materials || WebUntis.asksForMaterials(input)
        val text = if (wantsMaterials) {
            WebUntis.describeMaterials(lessons, day, now.toLocalDate(), WebUntis.parseMaterials(call.arg("setting.materials")))
        } else WebUntis.describeDay(lessons, day, now.toLocalDate())
        return ActionResult.Done(text)
    }

    private suspend fun lessons(target: WebUntis.Target, user: String, password: String, day: LocalDate): List<WebUntis.Lesson> = schoolLock.withLock {
        val key = "${target.host}|${target.school}|$user|$day"
        cache?.let { (k, at, list) -> if (k == key && System.currentTimeMillis() - at < CACHE_MS) return@withLock list }
        val login = WebUntis.parseLogin(rpc(target.url, WebUntis.authenticate(user, password), null))
        val cookie = "JSESSIONID=${login.sessionId}"
        try {
            val subjects = runCatching { WebUntis.parseSubjects(rpc(target.url, WebUntis.request("getSubjects"), cookie)) }.getOrDefault(emptyMap())
            val (type, id) = WebUntis.element(login)
            val list = WebUntis.parseLessons(rpc(target.url, WebUntis.timetable(type, id, day, day), cookie), subjects)
            cache = Triple(key, System.currentTimeMillis(), list)
            list
        } finally {
            runCatching { rpc(target.url, WebUntis.request("logout"), cookie) }
        }
    }

    private suspend fun rpc(url: String, body: String, cookie: String?): String {
        val headers = cookie?.let { mapOf("Cookie" to it) } ?: emptyMap()
        return when (val r = http.send("POST", url, headers, body, timeoutMs = 10_000)) {
            is NetResult.Ok -> if (r.value.code in 200..299) r.value.body
                else throw WebUntis.Failure("WebUntis ist gerade nicht erreichbar (HTTP ${r.value.code}).")
            is NetResult.Err -> throw WebUntis.Failure("WebUntis: ${r.error.userMessage()}.")
        }
    }

    // ───────────── Musikerkennung ─────────────

    private val songLock = Mutex()
    @Volatile private var lastSongAt = 0L

    /** Zuletzt erkannter Titel (für „Spiel das auf Spotify“), nur kurz gültig. */
    @Volatile private var lastFound: Pair<SongId.Outcome.Found, Long>? = null

    fun recentSong(): SongId.Outcome.Found? =
        lastFound?.takeIf { System.currentTimeMillis() - it.second < SongId.FOLLOW_UP_MS }?.first

    /** true, wenn der Skill installiert, eingeschaltet und mit Schlüssel eingerichtet ist. */
    fun songIdReady(): Boolean =
        connectors().get(SONGID_ID)?.takeIf { it.state.enabled }?.setting("api_token")?.isNotBlank() == true

    suspend fun recognize(): String = songLock.withLock {
        if (locked()) return@withLock "Im Privatsphäre- oder Gastmodus nehme ich nichts mit dem Mikrofon auf."
        val skill = connectors().get(SONGID_ID)
            ?: return@withLock "Installiere im Store den Skill „Musikerkennung“ und trag dort deinen AudD-Schlüssel ein."
        if (!skill.state.enabled) return@withLock "Der Skill „Musikerkennung“ ist ausgeschaltet."
        val token = skill.setting("api_token").trim()
        if (token.isEmpty()) return@withLock "Trag im Skill „Musikerkennung“ deinen AudD-Schlüssel ein."
        val wait = SongId.MIN_INTERVAL_MS - (System.currentTimeMillis() - lastSongAt)
        if (wait > 0) return@withLock "Einen Moment, ich habe gerade erst zugehört. Versuch es in ${(wait / 1000) + 1} Sekunden noch einmal."
        lastSongAt = System.currentTimeMillis()
        val wav = recordWav(SongId.SECONDS)
            ?: return@withLock "Ich komme gerade nicht ans Mikrofon. Prüfe die Mikrofon-Freigabe."
        val audio = android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP)
        val body = "api_token=" + URLEncoder.encode(token, "UTF-8") + "&audio=" + URLEncoder.encode(audio, "UTF-8")
        when (val r = http.send("POST", SongId.ENDPOINT, body = body, contentType = "application/x-www-form-urlencoded", timeoutMs = 20_000)) {
            is NetResult.Ok -> SongId.parse(r.value.body).also { o ->
                if (o is SongId.Outcome.Found) lastFound = o to System.currentTimeMillis()
            }.let(SongId::describe)
            is NetResult.Err -> "Die Musikerkennung ist gerade nicht erreichbar: ${r.error.userMessage()}."
        }
    }
}
