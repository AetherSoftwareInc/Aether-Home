package com.aether.home.core.school

import com.aether.home.core.connectors.GermanDateTime
import com.aether.home.core.connectors.StoreSearch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * WebUntis über die JSON-RPC-Schnittstelle (`/WebUntis/jsonrpc.do?school=…`), ohne Android, damit testbar.
 * Ablauf: authenticate → getSubjects + getTimetable → logout. Zugangsdaten liegen nur verschlüsselt auf dem Gerät.
 */
object WebUntis {
    private val json = Json { ignoreUnknownKeys = true }
    private val ymd = DateTimeFormatter.BASIC_ISO_DATE

    data class Login(val sessionId: String, val personType: Int, val personId: Int, val klasseId: Int)

    data class Lesson(
        val date: LocalDate,
        val start: Int,
        val end: Int,
        val subject: String,
        val cancelled: Boolean,
        val note: String = "",
    ) {
        val startText get() = "%d:%02d".format(start / 100, start % 100)
    }

    class Failure(message: String) : Exception(message)

    /** Normalisiert die Server-Angabe: „https://nessa.webuntis.com/WebUntis/?school=xy“ → Host + Schule. */
    data class Target(val host: String, val school: String) {
        val url get() = "https://$host/WebUntis/jsonrpc.do?school=" + java.net.URLEncoder.encode(school, "UTF-8")
    }

    fun target(server: String, school: String): Target? {
        val raw = server.trim()
        if (raw.isEmpty()) return null
        val noScheme = raw.removePrefix("https://").removePrefix("http://")
        val host = noScheme.substringBefore('/').substringBefore('?').lowercase()
        if (!Regex("[a-z0-9.-]+\\.[a-z]{2,}").matches(host)) return null
        val fromUrl = Regex("[?&]school=([^&#]+)").find(raw)?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it, "UTF-8") }
        val name = school.trim().ifEmpty { fromUrl.orEmpty() }
        if (name.isEmpty()) return null
        return Target(host, name)
    }

    fun request(method: String, params: JsonElement = JsonObject(emptyMap())): String = buildJsonObject {
        put("id", "aether")
        put("method", method)
        put("params", params)
        put("jsonrpc", "2.0")
    }.toString()

    fun authenticate(user: String, password: String): String = request(
        "authenticate",
        buildJsonObject { put("user", user); put("password", password); put("client", "AetherHome") },
    )

    fun timetable(type: Int, id: Int, from: LocalDate, to: LocalDate): String = request(
        "getTimetable",
        buildJsonObject {
            put("id", id); put("type", type)
            put("startDate", from.format(ymd).toInt()); put("endDate", to.format(ymd).toInt())
        },
    )

    /** Element für den Stundenplan: eigener Plan (Schüler = 5), sonst der Plan der Klasse (1). */
    fun element(login: Login): Pair<Int, Int> =
        if (login.personId > 0 && login.personType in 2..5) login.personType to login.personId else 1 to login.klasseId

    private fun result(body: String): JsonElement {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse { throw Failure("WebUntis hat eine unerwartete Antwort geliefert.") }
        (root["error"] as? JsonObject)?.let { err ->
            val code = (err["code"] as? JsonPrimitive)?.intOrNull
            throw Failure(errorText(code))
        }
        return root["result"] ?: JsonNull
    }

    fun errorText(code: Int?): String = when (code) {
        -8504 -> "WebUntis: Benutzername oder Passwort stimmt nicht."
        -8520 -> "WebUntis: Die Anmeldung ist abgelaufen. Versuch es gleich noch einmal."
        -8509, -8510, -8511 -> "WebUntis: Deine Schule gibt diesen Stundenplan für dein Konto nicht frei."
        -8500 -> "WebUntis: Die Schule wurde nicht gefunden. Prüfe Server und Schulname im Skill."
        else -> "WebUntis hat die Anfrage abgelehnt" + (code?.let { " (Fehler $it)" } ?: "") + "."
    }

    fun parseLogin(body: String): Login {
        val r = result(body) as? JsonObject ?: throw Failure("WebUntis hat keine Anmeldung zurückgegeben.")
        val session = r["sessionId"]?.jsonPrimitive?.content ?: throw Failure("WebUntis hat keine Anmeldung zurückgegeben.")
        fun int(k: String) = (r[k] as? JsonPrimitive)?.intOrNull ?: 0
        return Login(session, int("personType"), int("personId"), int("klasseId"))
    }

    fun parseSubjects(body: String): Map<Int, String> =
        (result(body) as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = (o["id"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val name = (o["longName"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                ?: (o["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            id to name
        }.toMap()

    fun parseLessons(body: String, subjects: Map<Int, String>): List<Lesson> =
        (result(body) as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val date = (o["date"] as? JsonPrimitive)?.content?.let { runCatching { LocalDate.parse(it, ymd) }.getOrNull() } ?: return@mapNotNull null
            val start = (o["startTime"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val end = (o["endTime"] as? JsonPrimitive)?.intOrNull ?: start
            val su = (o["su"] as? JsonArray)?.firstOrNull()?.let { it as? JsonObject }
            val subject = su?.let { s ->
                (s["id"] as? JsonPrimitive)?.intOrNull?.let { subjects[it] }
                    ?: (s["longname"] as? JsonPrimitive)?.content ?: (s["name"] as? JsonPrimitive)?.content
            } ?: (o["lstext"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: "Unterricht"
            val cancelled = (o["code"] as? JsonPrimitive)?.content == "cancelled"
            val note = (o["substText"] as? JsonPrimitive)?.content.orEmpty()
            Lesson(date, start, end, subject, cancelled, note)
        }.sortedWith(compareBy({ it.date }, { it.start }))

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()

    // ───────────── Sprache ─────────────

    /** Welcher Tag ist gemeint? „heute“, „morgen“, „am Montag“ – sonst: vor 15 Uhr heute, danach morgen. */
    fun dayFor(input: String, now: LocalDateTime): LocalDate {
        GermanDateTime.parse(input, now)?.let { return it.dateTime.toLocalDate() }
        return if (now.hour < 15) now.toLocalDate() else now.toLocalDate().plusDays(1)
    }

    fun asksForMaterials(input: String): Boolean =
        Regex("\\b(brauch\\w*|mitnehmen|einpacken|pack\\w*|schulsachen|ranzen|schultasche|material\\w*)\\b").containsMatchIn(StoreSearch.fold(input))

    private fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
        today -> "Heute"
        today.plusDays(1) -> "Morgen"
        today.plusDays(2) -> "Übermorgen"
        else -> "Am " + day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.GERMAN)
    }

    /** Gleiche Fächer direkt hintereinander (Doppelstunde) zusammenfassen. */
    private fun merged(lessons: List<Lesson>): List<Lesson> {
        val out = mutableListOf<Lesson>()
        for (l in lessons) {
            val last = out.lastOrNull()
            if (last != null && last.subject == l.subject && last.cancelled == l.cancelled && l.start - last.end <= 15) {
                out[out.lastIndex] = last.copy(end = l.end)
            } else out += l
        }
        return out
    }

    fun describeDay(all: List<Lesson>, day: LocalDate, today: LocalDate): String {
        val label = dayLabel(day, today)
        val lessons = merged(all.filter { it.date == day })
        if (lessons.isEmpty()) {
            val weekend = day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY
            return "$label hast du keinen Unterricht" + if (weekend) ", es ist Wochenende." else "."
        }
        val held = lessons.filter { !it.cancelled }
        val cancelled = lessons.filter { it.cancelled }.map { it.subject }.distinct()
        if (held.isEmpty()) return "$label fällt alles aus: ${cancelled.joinToString(", ")}."
        val first = held.first()
        val last = held.last()
        val endText = "%d:%02d".format(last.end / 100, last.end % 100)
        return buildString {
            append("$label beginnt die Schule um ${first.startText} mit ${first.subject}. ")
            append("Danach: ${held.drop(1).joinToString(", ") { it.subject }.ifEmpty { "nichts mehr" }}. ")
            append("Schluss ist um $endText.")
            if (cancelled.isNotEmpty()) append(" Fällt aus: ${cancelled.joinToString(", ")}.")
        }
    }

    /**
     * Zuordnung Fach → Material aus der Skill-Einstellung, eine Zeile je Fach:
     * „Mathe: Taschenrechner, Geodreieck“. Fächer werden auch über Teilwörter gefunden („Mathematik“ ↔ „Mathe“).
     */
    fun parseMaterials(text: String): Map<String, List<String>> =
        text.split('\n', ';').mapNotNull { line ->
            val i = line.indexOf(':').takeIf { it > 0 } ?: line.indexOf('=').takeIf { it > 0 } ?: return@mapNotNull null
            val subject = line.substring(0, i).trim()
            val items = line.substring(i + 1).split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (subject.isEmpty() || items.isEmpty()) null else subject to items
        }.toMap()

    private fun matches(subject: String, key: String): Boolean {
        val a = StoreSearch.fold(subject)
        val b = StoreSearch.fold(key)
        return a == b || a.startsWith(b) || b.startsWith(a) || a.split(' ').any { it == b }
    }

    fun describeMaterials(all: List<Lesson>, day: LocalDate, today: LocalDate, mapping: Map<String, List<String>>): String {
        val label = dayLabel(day, today)
        val subjects = all.filter { it.date == day && !it.cancelled }.map { it.subject }.distinct()
        if (subjects.isEmpty()) return "$label hast du keinen Unterricht, du brauchst nichts einzupacken."
        if (mapping.isEmpty()) {
            return "$label hast du ${subjects.joinToString(", ")}. Trag im WebUntis-Skill ein, was du für welches Fach brauchst, dann sag ich dir die Sachen."
        }
        val items = LinkedHashSet<String>()
        val unknown = mutableListOf<String>()
        for (s in subjects) {
            val hit = mapping.entries.firstOrNull { matches(s, it.key) }
            if (hit != null) items += hit.value else unknown += s
        }
        return buildString {
            if (items.isNotEmpty()) append("$label brauchst du: ${items.joinToString(", ")}.")
            else append("$label hast du ${subjects.joinToString(", ")}.")
            if (unknown.isNotEmpty()) append(" Für ${unknown.joinToString(", ")} ist nichts eingetragen.")
        }
    }
}
