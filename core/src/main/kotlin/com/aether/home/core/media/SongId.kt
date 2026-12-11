package com.aether.home.core.media

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** Musikerkennung über AudD (api.audd.io): Antwort auswerten, ohne Android. */
object SongId {
    const val ENDPOINT = "https://api.audd.io/"
    /** Aufnahmelänge: AudD braucht etwa 5–10 s, länger kostet nur Datenvolumen. */
    const val SECONDS = 8
    /** Mindestabstand zwischen zwei Erkennungen, damit das Kontingent nicht versehentlich leerläuft. */
    const val MIN_INTERVAL_MS = 15_000L

    sealed interface Outcome {
        data class Found(val title: String, val artist: String, val album: String = "") : Outcome
        data object NoMatch : Outcome
        data class Error(val message: String) : Outcome
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String): Outcome {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse { return Outcome.Error("Der Erkennungsdienst hat unerwartet geantwortet.") }
        val status = (root["status"] as? JsonPrimitive)?.content
        if (status == "error") {
            val code = ((root["error"] as? JsonObject)?.get("error_code") as? JsonPrimitive)?.intOrNull
            return Outcome.Error(errorText(code))
        }
        val r = root["result"] as? JsonObject ?: return Outcome.NoMatch
        fun s(k: String) = (r[k] as? JsonPrimitive)?.content?.trim().orEmpty()
        val title = s("title")
        if (title.isEmpty()) return Outcome.NoMatch
        return Outcome.Found(title, s("artist"), s("album"))
    }

    fun errorText(code: Int?): String = when (code) {
        900, 901 -> "Der AudD-Schlüssel im Skill „Musikerkennung“ fehlt oder stimmt nicht."
        902 -> "Das AudD-Kontingent ist aufgebraucht."
        300, 400, 500 -> "Die Aufnahme konnte nicht ausgewertet werden. Halte das Gerät näher an die Musik."
        else -> "Die Musikerkennung hat einen Fehler gemeldet" + (code?.let { " ($it)" } ?: "") + "."
    }

    /** Spotify-Befehl für einen erkannten Titel (läuft über den Spotify-Skill mit Rückfragen/Regeln). */
    fun spotifyCommand(found: Outcome.Found): String =
        "spiele " + listOf(found.title, found.artist).filter { it.isNotBlank() }.joinToString(" ") + " auf spotify"

    /** Wie lange „Spiel das“ sich auf die letzte Erkennung bezieht. */
    const val FOLLOW_UP_MS = 10 * 60_000L

    fun describe(o: Outcome): String = when (o) {
        is Outcome.Found -> "Das ist „${o.title}“" + (if (o.artist.isNotEmpty()) " von ${o.artist}" else "") + ". Sag „Spiel das auf Spotify“, wenn du es hören willst."
        Outcome.NoMatch -> "Ich habe das Lied nicht erkannt. Versuch es noch einmal, wenn die Musik lauter oder näher ist."
        is Outcome.Error -> o.message
    }
}
