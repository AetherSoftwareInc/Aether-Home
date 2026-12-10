package com.aether.home.core.transit

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URLEncoder
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/*
 * ÖPNV-Abfahrten über die freie, schlüssellose HAFAS-Schnittstelle von transport.rest
 * (Deutsche Bahn inkl. Nahverkehr): v6.db.transport.rest.
 *   Haltestelle suchen: /locations?query=…&results=3&poi=false&addresses=false
 *   Abfahrten:          /stops/{id}/departures?duration=60&results=8
 */

data class Stop(val id: String, val name: String)

data class Departure(
    val line: String,
    val direction: String,
    val planned: ZonedDateTime?,
    val actual: ZonedDateTime?,
    val delayMin: Int?,
    val platform: String?,
    val cancelled: Boolean,
    val product: String,
)

object Transit {
    const val HOST = "v6.db.transport.rest"
    private const val BASE = "https://$HOST"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun locationsUrl(query: String) = "$BASE/locations?query=${enc(query.trim())}&results=3&poi=false&addresses=false&linesOfStops=false"

    fun departuresUrl(stopId: String, durationMin: Int = 60, results: Int = 8) =
        "$BASE/stops/${enc(stopId)}/departures?duration=${durationMin.coerceIn(10, 240)}&results=${results.coerceIn(1, 20)}&remarks=false&linesOfStops=false"

    /** Erste Haltestelle aus einer Ortssuche. */
    fun parseStops(body: String): List<Stop> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonArray ?: return emptyList()
        return root.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val type = o.str("type")
            if (type != "stop" && type != "station") return@mapNotNull null
            val id = o.str("id") ?: return@mapNotNull null
            Stop(id, o.str("name") ?: id)
        }
    }

    fun parseDepartures(body: String, zone: ZoneId = ZoneId.systemDefault()): List<Departure> {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val arr = when (root) {
            is JsonArray -> root
            is JsonObject -> root["departures"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val line = (o["line"] as? JsonObject)
            val name = line?.str("name")?.replace(Regex("\\s+"), " ")?.trim() ?: return@mapNotNull null
            Departure(
                line = name,
                direction = o.str("direction")?.trim().orEmpty(),
                planned = o.str("plannedWhen")?.let { time(it, zone) },
                actual = o.str("when")?.let { time(it, zone) },
                delayMin = (o["delay"] as? JsonPrimitive)?.intOrNull?.let { Math.round(it / 60f) },
                platform = o.str("platform") ?: o.str("plannedPlatform"),
                cancelled = (o["cancelled"] as? JsonPrimitive)?.booleanOrNull == true,
                product = line.str("product").orEmpty(),
            )
        }.sortedBy { (it.actual ?: it.planned)?.toInstant() }
    }

    private fun time(s: String, zone: ZoneId) = runCatching { OffsetDateTime.parse(s).atZoneSameInstant(zone) }.getOrNull()

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.contentOrNull

    /** Für Karte und Sprache: „S 5 → Ostkreuz in 4 Min (+2)“. */
    fun line(d: Departure, now: ZonedDateTime): String {
        if (d.cancelled) return "${d.line} → ${shortDir(d.direction)}: fällt aus"
        val t = d.actual ?: d.planned
        val inMin = t?.let { Duration.between(now, it).toMinutes() }
        val whenText = when {
            t == null -> "?"
            inMin != null && inMin <= 0 -> "jetzt"
            inMin != null && inMin < 60 -> "in $inMin Min"
            else -> t.format(TIME)
        }
        val delay = d.delayMin?.takeIf { it > 0 }?.let { " (+$it)" } ?: ""
        val platform = d.platform?.takeIf { it.isNotBlank() }?.let { ", Gl. $it" } ?: ""
        return "${d.line} → ${shortDir(d.direction)} $whenText$delay$platform"
    }

    /** Sprechbar: „S 5 Richtung Ostkreuz in 4 Minuten“. */
    fun spoken(d: Departure, now: ZonedDateTime): String {
        if (d.cancelled) return "${d.line} Richtung ${shortDir(d.direction)} fällt aus"
        val t = d.actual ?: d.planned ?: return "${d.line} Richtung ${shortDir(d.direction)}"
        val min = Duration.between(now, t).toMinutes()
        val whenText = when {
            min <= 0 -> "jetzt"
            min == 1L -> "in einer Minute"
            min < 60 -> "in $min Minuten"
            else -> "um ${t.format(TIME)} Uhr"
        }
        val delay = d.delayMin?.takeIf { it >= 2 }?.let { ", $it Minuten verspätet" } ?: ""
        return "${d.line} Richtung ${shortDir(d.direction)} $whenText$delay"
    }

    /** Filter nach Linien („S5, U1“) bzw. Richtung (Teilwort). */
    fun filter(list: List<Departure>, lines: String, direction: String): List<Departure> {
        val wanted = lines.split(',', ';').map { it.replace(" ", "").lowercase() }.filter { it.isNotEmpty() }
        val dir = direction.trim().lowercase()
        return list.filter { d ->
            (wanted.isEmpty() || d.line.replace(" ", "").lowercase() in wanted) &&
                (dir.isEmpty() || d.direction.lowercase().contains(dir))
        }
    }

    private fun shortDir(d: String) = d.removePrefix("S+U ").removePrefix("S ").removePrefix("U ").trim().ifEmpty { "?" }

    @Suppress("unused")
    private fun JsonElement.asObj() = this as? JsonObject
}
