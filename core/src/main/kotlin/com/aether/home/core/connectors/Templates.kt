package com.aether.home.core.connectors

import java.net.URLEncoder

/**
 * Platzhalter-Vorlagen für Manifeste: `{name}`, `{setting.key}` und Filter wie `{text|url}`.
 *
 * Filter:
 *   url    – URL-kodiert (für Query-Parameter, z. B. WhatsApp-Links)
 *   path   – URL-kodiert als Pfadsegment (Leerzeichen als %20)
 *   json   – als JSON-String-Inhalt maskiert (ohne Anführungszeichen)
 *   digits – nur Ziffern
 *   intl   – Telefonnummer international ohne „+“ (0170… -> 49170…, Ländervorwahl aus `country_code`)
 *   number – erste Zahl im Text (auch „fünfzig“ -> 50), sonst leer
 *   lower  – kleingeschrieben
 *   entity – Raumname -> Smart-Home-Entity über die Einstellung `rooms` („wohnzimmer=light.wz, bad=light.bad“);
 *            ohne Zuordnung: Domäne der Standard-Entity + Raumname („light.wohnzimmer“)
 *   onoff  – Gerätezustand auf Deutsch („on“ -> „an“)
 *
 * Ein `?` macht den Platzhalter optional: `{subject?}` wird zu "" statt als „fehlt“ gemeldet.
 */
object Templates {

    // Die schließende Klammer MUSS escaped sein: Androids ICU-Regex wirft sonst beim
    // Klassen-Init eine PatternSyntaxException (JVM-Tests merken das nicht).
    private val placeholder = Regex("\\{([a-zA-Z0-9_.]+)(\\?)?((?:\\|[a-z]+)*)\\}")

    data class Rendered(val text: String, val missing: List<String>)

    fun render(template: String, values: Map<String, String>): Rendered {
        val missing = mutableListOf<String>()
        val text = placeholder.replace(template) { m ->
            val key = m.groupValues[1]
            val optional = m.groupValues[2] == "?"
            val filters = m.groupValues[3].split('|').filter { it.isNotEmpty() }
            val raw = values[key]
            if (raw.isNullOrEmpty()) {
                if (!optional) missing += key
                ""
            } else {
                filters.fold(raw) { acc, f -> applyFilter(f, acc, values) }
            }
        }
        return Rendered(text, missing.distinct())
    }

    /** Alle Platzhalter-Namen einer Vorlage (z. B. für Formulare). */
    fun placeholders(template: String): List<String> = placeholder.findAll(template).map { it.groupValues[1] }.distinct().toList()

    private fun applyFilter(filter: String, value: String, values: Map<String, String>): String = when (filter) {
        "url" -> URLEncoder.encode(value, Charsets.UTF_8)
        "path" -> URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")
        "json" -> jsonEscape(value)
        "digits" -> value.filter { it.isDigit() }
        "intl" -> internationalPhone(value, values["setting.country_code"] ?: values["country_code"] ?: "49")
        "number" -> GermanNumbers.firstNumber(value)?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: ""
        "lower" -> value.lowercase()
        "entity" -> entity(value, values)
        "onoff" -> when (value.lowercase()) {
            "on" -> "an"; "off" -> "aus"; "heat" -> "an (heizen)"; "unavailable" -> "nicht erreichbar"; "unknown" -> "unbekannt"
            else -> value
        }
        else -> value
    }

    fun entity(value: String, values: Map<String, String>): String {
        val v = value.trim()
        if (Regex("^[a-z_]+\\.[a-z0-9_]+$").matches(v)) return v
        val wanted = StoreSearch.fold(v).removePrefix("im ").removePrefix("in der ").trim()
        val rooms = values["setting.rooms"].orEmpty().split(',', ';', '\n').mapNotNull { pair ->
            val parts = pair.split('=', limit = 2).map { it.trim() }
            if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) StoreSearch.fold(parts[0]) to parts[1] else null
        }
        rooms.firstOrNull { it.first == wanted || StoreSearch.stem(it.first) == StoreSearch.stem(wanted) }?.let { return it.second }
        val domain = values["setting.entity"]?.substringBefore('.', "")?.takeIf { it.isNotEmpty() } ?: return v
        return domain + "." + wanted.replace(' ', '_')
    }

    fun internationalPhone(input: String, countryCode: String): String {
        val trimmed = input.trim()
        val digits = trimmed.filter { it.isDigit() }
        return when {
            trimmed.startsWith("+") -> digits
            digits.startsWith("00") -> digits.drop(2)
            digits.startsWith("0") -> countryCode.filter { it.isDigit() } + digits.drop(1)
            else -> digits
        }
    }

    fun jsonEscape(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }
}

/** Deutsche Zahlwörter („fünfzig“, „einundzwanzig“) und Ziffern („21,5“) erkennen. */
object GermanNumbers {
    private val digits = Regex("-?\\d+(?:[.,]\\d+)?")
    private val units = mapOf(
        "null" to 0, "ein" to 1, "eins" to 1, "eine" to 1, "einen" to 1, "zwei" to 2, "zwo" to 2, "drei" to 3, "vier" to 4,
        "fünf" to 5, "fuenf" to 5, "sechs" to 6, "sieben" to 7, "acht" to 8, "neun" to 9, "zehn" to 10, "elf" to 11,
        "zwölf" to 12, "zwoelf" to 12, "dreizehn" to 13, "vierzehn" to 14, "fünfzehn" to 15, "fuenfzehn" to 15,
        "sechzehn" to 16, "siebzehn" to 17, "achtzehn" to 18, "neunzehn" to 19,
    )
    private val tens = mapOf(
        "zwanzig" to 20, "dreißig" to 30, "dreissig" to 30, "vierzig" to 40, "fünfzig" to 50, "fuenfzig" to 50,
        "sechzig" to 60, "siebzig" to 70, "achtzig" to 80, "neunzig" to 90,
    )

    fun firstNumber(text: String): Double? {
        digits.find(text)?.let { return it.value.replace(',', '.').toDoubleOrNull() }
        for (word in text.lowercase().split(Regex("[^a-zäöüß]+"))) parseWord(word)?.let { return it.toDouble() }
        return null
    }

    fun parseWord(word: String): Int? {
        if (word.isEmpty()) return null
        if (word == "hundert" || word == "einhundert") return 100
        units[word]?.let { return it }
        tens[word]?.let { return it }
        // „einundzwanzig“, „fünfundachtzig“
        val idx = word.indexOf("und")
        if (idx > 0) {
            val u = units[word.substring(0, idx)]
            val t = tens[word.substring(idx + 3)]
            if (u != null && t != null && u in 1..9) return t + u
        }
        return null
    }
}
