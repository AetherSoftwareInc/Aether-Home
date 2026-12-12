package com.aether.home.core.tools

import com.aether.home.core.connectors.StoreSearch
import kotlinx.serialization.Serializable

/*
 * Dashboard-Werkzeuge seit 0.9: Mini-Memory, Fokus-Modus, Gäste-WLAN, Fernsteuerung (Wake-on-LAN,
 * Webhooks, SSH), Spotify, Übersetzer, Gastprofil. Reine Logik – unit-getestet.
 */

// ───────────── Mini-Memory („Merk dir …“) ─────────────

@Serializable
data class MemoryFact(val key: String, val label: String, val value: String, val updatedAt: Long = 0L)

sealed interface MemoryCommand {
    data class Remember(val label: String, val value: String) : MemoryCommand
    data class Recall(val query: String, val strict: Boolean) : MemoryCommand
    data class Forget(val query: String) : MemoryCommand
    data object ListAll : MemoryCommand
}

object MiniMemory {
    const val MAX_FACTS = 100
    const val MAX_VALUE = 240

    private val remember = Regex("^(?:merk|merke) dir,? (?:bitte )?(?:dass )?(.{1,60}?)(?::\\s*| doppelpunkt | ist | sind | lautet | liegt | steht )(.{1,240})$", RegexOption.IGNORE_CASE)
    private val rememberFree = Regex("^(?:merk|merke) dir,? (?:bitte )?(?:dass )?(.{3,240})$", RegexOption.IGNORE_CASE)
    private val recall = Regex("^(?:wie (?:lautet|lauten|ist|war)|was (?:ist|war|sind)|wo (?:ist|sind|liegt|liegen|steht|stehen)|wann (?:ist|war)|welche[rsn]? (?:ist|war)) (.{1,65}?)[?.!]?$", RegexOption.IGNORE_CASE)
    private val recallExplicit = Regex("^(?:was weißt du über|was weisst du ueber|was weißt du ueber|erinnerst du dich an|was hast du dir (?:zu|über|ueber)) (.{1,65}?)(?: gemerkt)?[?.!]?$", RegexOption.IGNORE_CASE)
    private val forget = Regex("^(?:vergiss|lösche|loesche|entferne) (?:bitte )?(?:was du (?:dir )?(?:über|ueber|zu) )?(.{1,65}?)(?: gemerkt hast)?(?: aus (?:dem|deinem) (?:gedächtnis|gedaechtnis|memory))?[.!]?$", RegexOption.IGNORE_CASE)
    private val listAll = Regex("^(?:was hast du dir (?:alles )?gemerkt|zeig (?:mir )?(?:dein|das) (?:gedächtnis|gedaechtnis|mini-memory|memory)|was weißt du über mich|was weisst du ueber mich)[?.!]?$", RegexOption.IGNORE_CASE)

    private val date = """((?:[1-9]|[12][0-9]|3[01])\.?(?:\s+|(?<=\.))(?:jan(?:uar)?|feb(?:ruar)?|märz|maerz|mär|mrz|apr(?:il)?|mai|jun(?:i)?|jul(?:i)?|aug(?:ust)?|sep(?:t(?:ember)?)?|okt(?:ober)?|nov(?:ember)?|de[cz](?:ember)?))"""
    private val birthdayStatement = Regex(
        """^(?:ich (?:hab|habe) am $date geburtstag|mein geburtstag ist am $date)$""",
        RegexOption.IGNORE_CASE,
    )

    /** Was niemals gespeichert wird (Zugangsdaten, Karten-/Kontonummern). */
    private val secret = Regex("(passwort|passwörter|kennwort|pin\\b|pin-|puk|\\btan\\b|token|geheimzahl|zugangsdaten|api[- ]?key|iban|kreditkarte|cvv|sicherheitscode)", RegexOption.IGNORE_CASE)
    private val longNumber = Regex("\\d[\\d\\s-]{14,}\\d")

    fun parse(input: String): MemoryCommand? {
        val t = input.trim().trimEnd('.', '!')
        val statement = t.replace(Regex("^(?:merk|merke) dir,? (?:bitte )?(?:dass )?", RegexOption.IGNORE_CASE), "")
        birthdayStatement.matchEntire(statement)?.let { match ->
            val value = match.groupValues.drop(1).first { it.isNotBlank() }
            return MemoryCommand.Remember("mein Geburtstag", value)
        }
        if (Regex("^(?:wann habe? ich geburtstag|wann ist mein geburtstag)[?]?$", RegexOption.IGNORE_CASE).matches(t)) {
            return MemoryCommand.Recall("mein Geburtstag", strict = false)
        }
        if (listAll.matches(t)) return MemoryCommand.ListAll
        remember.matchEntire(t)?.let { m -> return MemoryCommand.Remember(m.groupValues[1].trim(), m.groupValues[2].trim().trimEnd('.')) }
        rememberFree.matchEntire(t)?.let { m -> return MemoryCommand.Remember("", m.groupValues[1].trim()) }
        forget.matchEntire(t)?.let { m ->
            val q = m.groupValues[1].trim()
            // „Lösche den Timer/Wecker/Liste“ gehört dem Haushalt – nur „vergiss“ ist immer Memory.
            if (!t.lowercase().startsWith("vergiss") && Regex("(timer|wecker|alarm|liste|erinnerung|notiz)", RegexOption.IGNORE_CASE).containsMatchIn(q)) return null
            return MemoryCommand.Forget(q)
        }
        recallExplicit.matchEntire(t)?.let { m -> return MemoryCommand.Recall(m.groupValues[1].trim(), strict = false) }
        recall.matchEntire(t)?.let { m -> return MemoryCommand.Recall(m.groupValues[1].trim(), strict = true) }
        return null
    }

    fun isSecret(text: String): Boolean = secret.containsMatchIn(text) || longNumber.containsMatchIn(text)

    /** „meine WLAN-Nummer“ → „wlan nummer“. */
    fun key(label: String): String {
        val f = StoreSearch.fold(label).replace(Regex("[^a-z0-9 ]+"), " ")
        return f.split(' ').filter { it.isNotBlank() && it !in fillers }.joinToString(" ").trim()
    }

    private val fillers = setOf("mein", "meine", "meinen", "meinem", "meiner", "meines", "der", "die", "das", "den", "dem", "des", "unser", "unsere", "unseren", "unserem", "ein", "eine", "von", "vom", "fuer")

    /** Neuer/aktualisierter Fakt; null = abgelehnt (Geheimnis/leer). */
    fun upsert(facts: List<MemoryFact>, label: String, value: String, now: Long): Pair<List<MemoryFact>, MemoryFact>? {
        val v = value.trim().take(MAX_VALUE)
        val l = label.trim().ifBlank { v.split(' ').take(6).joinToString(" ") }
        if (v.isBlank() || isSecret(l) || isSecret(v)) return null
        val k = key(if (label.isBlank()) v else l).ifBlank { return null }
        val fact = MemoryFact(k, l.take(60), v, now)
        val rest = facts.filterNot { it.key == k }
        return (listOf(fact) + rest).take(MAX_FACTS) to fact
    }

    /** Exakter Schlüssel oder vollständiger Treffer aller Suchwörter. */
    fun find(facts: List<MemoryFact>, query: String): MemoryFact? {
        val k = key(query)
        if (k.isBlank()) return null
        facts.firstOrNull { it.key == k }?.let { return it }
        val q = k.split(' ').map { StoreSearch.stem(it) }.toSet()
        return facts.map { f ->
            val words = (f.key + " " + key(f.value)).split(' ').map { StoreSearch.stem(it) }.toSet()
            f to q.count { it in words }
        }.firstOrNull { (_, n) -> n == q.size }?.first
    }

    fun answer(f: MemoryFact): String =
        if (f.label.isBlank() || StoreSearch.fold(f.value).startsWith(StoreSearch.fold(f.label))) "Du hast mir gesagt: ${f.value}."
        else "${f.label.replaceFirstChar { it.uppercase() }}: ${f.value}."

    /** Kleine, explizit zur Frage passende Auswahl statt aller gespeicherten Fakten. */
    fun context(facts: List<MemoryFact>, request: String): String {
        val folded = StoreSearch.fold(request)
        val query = " ${key(request)} "
        return facts.asSequence().filter { fact ->
            val label = key(fact.label)
            val personal = StoreSearch.fold(fact.label).substringBefore(' ') in personalLabels
            val personalQuery = " $folded "
            label.isNotBlank() && " $label " in query &&
                (!personal || personalLabels.any { " $it $label " in personalQuery })
        }.take(3).joinToString("; ") { "${it.label}: ${it.value}" }
    }

    private val personalLabels = setOf("mein", "meine", "meinen", "meinem", "meiner", "meines", "unser", "unsere", "unseren", "unserem")
}

// ───────────── Fokus-Modus ─────────────

sealed interface FocusCommand {
    data class Start(val minutes: Int) : FocusCommand
    data object Stop : FocusCommand
    data object Status : FocusCommand
}

object Focus {
    const val DEFAULT_MINUTES = 25

    private val start1 = Regex("^(?:starte?|beginne?|aktiviere?)? ?(?:einen |den )?(\\d{1,3}) ?(?:min|minuten) (?:fokus|lern|konzentrations)(?:[ -]?(?:modus|zeit|session|phase))?$")
    private val start2 = Regex("^(?:starte?|beginne?|aktiviere?)? ?(?:den |einen )?(?:fokus|lern|konzentrations)(?:[ -]?(?:modus|zeit|session|phase))?(?: (?:an|ein))?(?: (?:für|fuer) (\\d{1,3}) ?(?:min|minuten))?$")
    private val stop = Regex("^(?:fokus|lern|konzentrations)(?:[ -]?(?:modus|zeit|session|phase))? (?:beenden|stopp?|stoppen|aus|abbrechen)$|^(?:beende|stoppe?) (?:den )?(?:fokus|lern)(?:[ -]?modus)?$")
    private val status = Regex("^wie lange (?:noch )?(?:fokus|lern(?:en)?)(?:[ -]?modus)?$|^wie lange läuft (?:der )?fokus(?:[ -]?modus)? noch$")

    fun parse(input: String): FocusCommand? {
        val t = input.trim().lowercase().trimEnd('.', '!', '?').replace("fokusmodus", "fokus-modus").replace("lernmodus", "lern-modus")
        stop.matchEntire(t)?.let { return FocusCommand.Stop }
        status.matchEntire(t)?.let { return FocusCommand.Status }
        start1.matchEntire(t)?.let { return FocusCommand.Start(it.groupValues[1].toInt().coerceIn(1, 240)) }
        start2.matchEntire(t)?.let { m -> return FocusCommand.Start(m.groupValues[1].toIntOrNull()?.coerceIn(1, 240) ?: DEFAULT_MINUTES) }
        return null
    }

    fun clock(remainingMs: Long): String {
        val s = (remainingMs / 1000).coerceAtLeast(0)
        return "%02d:%02d".format(s / 60, s % 60)
    }
}

// ───────────── Gäste-WLAN (QR) ─────────────

object WifiQr {
    private fun escape(s: String) = s.replace(Regex("([\\\\;,\":])"), "\\\\$1")

    /** Standard-Format, das Android/iOS-Kameras direkt verstehen. */
    fun payload(ssid: String, password: String, hidden: Boolean = false, security: String = "WPA"): String =
        "WIFI:T:" + (if (password.isEmpty()) "nopass" else security) + ";S:" + escape(ssid) + ";" +
            (if (password.isEmpty()) "" else "P:" + escape(password) + ";") + (if (hidden) "H:true;" else "") + ";"

    private val show = Regex("^(?:zeig|zeige) (?:mir |uns )?(?:das |den )?(?:gäste|gaeste|gast)[- ]?(?:wlan|wifi|netz|netzwerk)(?:[- ]?(?:passwort|code|qr[- ]?code))?$|^(?:wlan|wifi)[- ]?(?:für|fuer) (?:gäste|gaeste)$|^(?:wie (?:lautet|ist) das )?(?:gäste|gaeste)[- ]?(?:wlan|wifi)(?:[- ]?passwort)?$")
    fun isShowCommand(input: String): Boolean = show.matches(input.trim().lowercase().trimEnd('.', '!', '?'))
}

// ───────────── Fernsteuerung (Wake-on-LAN, Webhooks, SSH) ─────────────

data class NamedEntry(val name: String, val value: String)

object Remote {
    /** „AA:BB:CC:DD:EE:FF“, „AA-BB-…“ oder „AABBCCDDEEFF“ → 6 Bytes; null bei ungültig. */
    fun parseMac(mac: String): ByteArray? {
        val hex = mac.trim().replace(Regex("[:\\-. ]"), "")
        if (!Regex("[0-9a-fA-F]{12}").matches(hex)) return null
        return ByteArray(6) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    /** 6×0xFF + 16× MAC = 102 Bytes. */
    fun magicPacket(mac: ByteArray): ByteArray {
        require(mac.size == 6)
        return ByteArray(6) { 0xFF.toByte() } + ByteArray(16 * 6) { mac[it % 6] }
    }

    /** „PC=192.168.1.20“ oder mehrere Zeilen/Semikolons „NAS neustarten=sudo reboot“. */
    fun entries(text: String): List<NamedEntry> = text.split('\n', ';')
        .mapNotNull { line ->
            val i = line.indexOf('=')
            if (i <= 0) null else NamedEntry(line.substring(0, i).trim(), line.substring(i + 1).trim()).takeIf { it.name.isNotBlank() && it.value.isNotBlank() }
        }

    /** Passender Eintrag für einen gesprochenen Namen; bei nur einem Eintrag ohne Namen dieser. */
    fun pick(entries: List<NamedEntry>, spoken: String): NamedEntry? {
        if (entries.isEmpty()) return null
        val q = StoreSearch.fold(spoken).trim()
        if (q.isBlank()) return entries.singleOrNull()
        entries.firstOrNull { StoreSearch.fold(it.name) == q }?.let { return it }
        val words = q.split(' ').filter { it.length > 2 }.map { StoreSearch.stem(it) }
        return entries.map { e ->
            val ew = StoreSearch.fold(e.name).split(' ').map { StoreSearch.stem(it) }
            e to words.count { w -> ew.any { it.startsWith(w) || w.startsWith(it) } }
        }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
    }

    /** Nur private IPv4-Adressen / lokale Hostnamen im Heimnetz. */
    fun isHomeHost(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".fritz.box") || h.endsWith(".home.arpa")) return true
        val p = h.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        return p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)
    }
}

// ───────────── Spotify ─────────────

object Spotify {
    const val PACKAGE = "com.spotify.music"

    /** Playlist-ID aus Link, URI oder ID. */
    fun playlistId(value: String): String? =
        Regex("(?:spotify:playlist:|open\\.spotify\\.com/(?:intl-[a-z]+/)?playlist/)?([A-Za-z0-9]{22})(?:\\?.*)?").find(value.trim())?.groupValues?.get(1)

    fun playlistUri(id: String) = "spotify:playlist:$id"
}

// ───────────── Übersetzer ─────────────

data class Language(val code: String, val name: String, val stems: List<String>)

object Translate {
    val languages = listOf(
        Language("de", "Deutsch", listOf("deutsch")),
        Language("en", "Englisch", listOf("englisch", "english")),
        Language("pl", "Polnisch", listOf("polnisch")),
        Language("ru", "Russisch", listOf("russisch")),
        Language("uk", "Ukrainisch", listOf("ukrainisch")),
        Language("fr", "Französisch", listOf("franzoesisch", "franzosisch")),
        Language("es", "Spanisch", listOf("spanisch")),
        Language("it", "Italienisch", listOf("italienisch")),
        Language("tr", "Türkisch", listOf("tuerkisch", "turkisch")),
        Language("nl", "Niederländisch", listOf("niederlaendisch", "hollaendisch")),
    )

    fun language(spoken: String): Language? {
        val f = StoreSearch.fold(spoken).trim().removePrefix("dem ").removePrefix("die ").trim()
        return languages.firstOrNull { l -> l.code == f || l.stems.any { f.startsWith(it) } }
    }

    /** Übersetzungs-Anweisung an die Cloud-KI. */
    fun instruction(text: String, from: Language?, to: Language): String =
        "Übersetze den folgenden Text ${from?.let { "aus dem ${it.name}en " } ?: ""}ins ${to.name}e. " +
            "Antworte nur mit der Übersetzung, ohne Anführungszeichen, Erklärung oder Aussprachehilfe.\nText: $text"

    fun cleanText(raw: String): String = raw.trim().trim('"', '„', '“', '\'').trimEnd('?', '.', '!').trim()
}

// ───────────── Gastprofil ─────────────

object GuestMode {
    /** Konnektoren mit persönlichen Daten – im Gastmodus gesperrt. */
    val privateConnectors = setOf("aether.whatsapp", "aether.messenger", "aether.email", "aether.calendar", "aether.images", "aether.remote")

    private val on = Regex("^(?:gast|gäste|gaeste)[- ]?(?:modus|profil) (?:an|ein|aktivieren|starten)$|^(?:aktiviere|starte) (?:den |das )?(?:gast|gäste|gaeste)[- ]?(?:modus|profil)$")
    private val off = Regex("^(?:gast|gäste|gaeste)[- ]?(?:modus|profil) (?:aus|beenden|deaktivieren)$|^(?:beende|deaktiviere) (?:den |das )?(?:gast|gäste|gaeste)[- ]?(?:modus|profil)$|^(?:entsperre?|öffne|oeffne) (?:mein |das )?(?:privates? )?profil$")

    /** true = an, false = aus, null = kein Gastmodus-Befehl. */
    fun parse(input: String): Boolean? {
        val t = input.trim().lowercase().trimEnd('.', '!').replace("gastmodus", "gast-modus").replace("gastprofil", "gast-profil")
        return when {
            on.matches(t) -> true
            off.matches(t) -> false
            else -> null
        }
    }
}
