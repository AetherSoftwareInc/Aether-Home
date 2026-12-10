package com.aether.home.core.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/*
 * Lokale Kopplung zweier Aether-Geräte im Heimnetz (Intercom & Aether Fast Drop) – ohne Cloud.
 *
 *  Erkennung: NSD/mDNS-Dienst „_aetherhome._tcp“.
 *  Transport: schlanker HTTP-Endpunkt (nur private IP-Adressen, nur mit Kopplungscode).
 *  Sicherheit: Beide Geräte tragen denselben Kopplungscode ein. Jede Anfrage trägt einen
 *    zeitgebundenen HMAC-SHA256 (Code, Zeitstempel, Pfad, Inhalt-Hash) – der Code selbst wird
 *    nie übertragen; alte/abgefangene Anfragen sind nach 2 Minuten wertlos.
 */

object LinkProtocol {
    const val SERVICE_TYPE = "_aetherhome._tcp."
    const val VERSION = 1
    const val HEADER_TIME = "X-Aether-Time"
    const val HEADER_SIG = "X-Aether-Sig"
    const val HEADER_FROM = "X-Aether-From"
    const val MAX_TEXT = 2_000
    const val MAX_FILE_BYTES = 25L * 1024 * 1024
    const val MAX_AUDIO_BYTES = 2L * 1024 * 1024
    const val MAX_SKEW_MS = 120_000L

    const val PATH_PING = "/v1/ping"
    const val PATH_DEVICE_SETTINGS = "/v1/device-settings"
    const val PATH_ANNOUNCE = "/v1/announce"
    const val PATH_DROP = "/v1/drop"
    const val PATH_FILE = "/v1/file"
    const val PATH_AUDIO = "/v1/audio"
    /** Fernbedienung vom Handy aus (Zustand lesen, Wecker, Liste, Musik, Befehle). */
    const val PATH_REMOTE = "/v1/remote"
    /** Ohne Code: „Wer bist du?“ (nur Name und Art des Geräts). */
    const val PATH_HELLO = "/v1/hello"
    /** Fast Drop v2: ein Element (Text oder Datei) mit ID – idempotent, Antwort enthält die Prüfsumme als Empfangsbestätigung. */
    const val PATH_V2_ITEM = "/v2/item"
    /** Merkmal in [LinkPing.features]: Gerät spricht Fast Drop v2. */
    const val FEATURE_DROP2 = "drop2"
    /** Ohne Code: Kopplungs-Anfrage – muss am Zielgerät per Tippen bestätigt werden, dann kommt der Code zurück. */
    const val PATH_PAIR = "/v1/pair"

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    /** Kopplungscode normalisieren: nur Ziffern/Buchstaben, Großschreibung egal. */
    fun normalizeCode(code: String): String = code.filter { it.isLetterOrDigit() }.uppercase()

    fun isValidCode(code: String): Boolean = normalizeCode(code).length in 6..32

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sign(code: String, timeMs: Long, path: String, bodySha256: String): String {
        val key = normalizeCode(code).toByteArray()
        val msg = "$VERSION|$timeMs|$path|$bodySha256".toByteArray()
        return hmacSha256Hex(key, msg)
    }

    /** Prüft Signatur und Zeitfenster. Vergleich in konstanter Zeit. */
    fun verify(code: String, timeHeader: String?, sig: String?, path: String, bodySha256: String, nowMs: Long): Boolean {
        if (!isValidCode(code)) return false
        val t = timeHeader?.toLongOrNull() ?: return false
        if (kotlin.math.abs(nowMs - t) > MAX_SKEW_MS) return false
        val expected = sign(code, t, path, bodySha256)
        val given = sig?.lowercase() ?: return false
        return MessageDigest.isEqual(expected.toByteArray(), given.toByteArray())
    }

    private fun hmacSha256Hex(key: ByteArray, msg: ByteArray): String {
        val block = 64
        var k = key
        if (k.size > block) k = MessageDigest.getInstance("SHA-256").digest(k)
        k = k.copyOf(block)
        val ipad = ByteArray(block) { (k[it].toInt() xor 0x36).toByte() }
        val opad = ByteArray(block) { (k[it].toInt() xor 0x5c).toByte() }
        val md = MessageDigest.getInstance("SHA-256")
        val inner = md.digest(ipad + msg)
        return md.digest(opad + inner).joinToString("") { "%02x".format(it) }
    }

    /** Nur private Heimnetz-Adressen (IPv4 RFC 1918, Link-Local, IPv6 ULA/Link-Local). */
    fun isPrivateAddress(ip: String): Boolean {
        val a = ip.removePrefix("/").substringBefore('%').lowercase()
        if (a.startsWith("::ffff:")) return isPrivateAddress(a.removePrefix("::ffff:"))
        val p = a.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size == 4) return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168) ||
            (p[0] == 169 && p[1] == 254) || p[0] == 127
        return a.startsWith("fe80:") || a.startsWith("fc") || a.startsWith("fd") || a == "::1"
    }

    /** Dateiname sicher machen (kein Pfad, keine Steuerzeichen). */
    fun safeFileName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
            .filter { it.isLetterOrDigit() || it in "._- ()äöüÄÖÜß" }
            .trim().trimStart('.')
        return base.take(80).ifEmpty { "datei" }
    }
}

@Serializable
data class LinkPing(val name: String, val mode: String = "", val version: Int = LinkProtocol.VERSION, val settingsAllowed: Boolean = false, val features: List<String> = emptyList())

@Serializable
data class LinkedDeviceSettings(val wakeWord: String, val sensitivity: Int, val mic: String, val speakReplies: Boolean)

/** Text-Durchsage (wird auf dem Zielgerät vorgelesen). */
@Serializable
data class Announcement(val from: String, val text: String)

enum class DropKind { TEXT, LINK, FILE, AUDIO }

/** Aether Fast Drop: Text oder Link (Dateien kommen über [LinkProtocol.PATH_FILE]). */
@Serializable
data class DropPayload(val from: String, val text: String)

/** Ein empfangenes Element im Posteingang (Metadaten; Dateien liegen in filesDir/drop/). */
@Serializable
data class DropItem(
    val id: String,
    val kind: DropKind,
    val from: String,
    val text: String = "",
    val fileName: String = "",
    val mime: String = "",
    val size: Long = 0,
    val receivedAt: Long,
)

object DropLogic {
    private val urlPattern = Regex("^(https?://\\S+)$", RegexOption.IGNORE_CASE)

    fun kindOf(text: String): DropKind = if (urlPattern.matches(text.trim())) DropKind.LINK else DropKind.TEXT

    /** Posteingang klein halten (Speicher!): neueste zuerst, höchstens [max] Einträge. */
    fun trim(items: List<DropItem>, max: Int = 30): Pair<List<DropItem>, List<DropItem>> {
        val sorted = items.sortedByDescending { it.receivedAt }
        return sorted.take(max) to sorted.drop(max)
    }

    fun describe(item: DropItem): String = when (item.kind) {
        DropKind.TEXT -> "Text von ${item.from}: ${item.text.take(120)}"
        DropKind.LINK -> "Link von ${item.from}: ${item.text}"
        DropKind.FILE -> "Datei von ${item.from}: ${item.fileName}"
        DropKind.AUDIO -> "Durchsage von ${item.from}"
    }
}

/** Sprachbefehle für Durchsagen/Aether Fast Drop. */
sealed interface LinkCommand {
    data class Announce(val text: String) : LinkCommand
    data object SendClipboard : LinkCommand
    data object ShowInbox : LinkCommand
}

object LinkParser {
    private val announce = Regex("^(?:aether[ ,]*)?(?:mach(?:e)? (?:eine |die )?)?(?:durchsage|ansage|intercom|sag (?:im|dem) (?:wohnzimmer|dashboard|anderen geraet|anderen gerät))[:,]?\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val inbox = Regex("\\b((?:aether )?(?:quick|fast)[ -]?drop|empfangene (dateien|links|nachrichten)|was (wurde|hat das handy) (mir )?geschickt)\\b", RegexOption.IGNORE_CASE)
    private val clip = Regex("\\b(schick|sende|teile?)\\b.*\\b(zwischenablage|klemmbrett)\\b", RegexOption.IGNORE_CASE)

    fun parse(input: String): LinkCommand? {
        val t = input.trim().trimEnd('.', '!')
        announce.find(t)?.let { m -> m.groupValues[1].trim().takeIf { it.length >= 2 }?.let { return LinkCommand.Announce(it.take(LinkProtocol.MAX_TEXT)) } }
        if (clip.containsMatchIn(t)) return LinkCommand.SendClipboard
        if (inbox.containsMatchIn(t)) return LinkCommand.ShowInbox
        return null
    }
}

/** Fernbedienungs-Anfrage: [action] z. B. "state", "media", "volume", "alarm.add", "command". */
@Serializable
data class RemoteRequest(val action: String, val args: Map<String, String> = emptyMap())

@Serializable
data class RemoteAlarm(val id: String, val hour: Int, val minute: Int, val days: Set<Int>, val enabled: Boolean, val label: String? = null)

@Serializable
data class RemoteTimer(val id: String, val label: String? = null, val endsAtMs: Long)

@Serializable
data class RemoteItem(val id: String, val text: String, val done: Boolean)

@Serializable
data class RemoteAlarmSettings(
    val gentle: Boolean = true, val source: String = "ringtone", val toneName: String = "", val spotifyPlaylist: String = "",
    val fadeMinutes: Int = 3, val maxVolume: Int = 50, val flash: Boolean = false, val briefing: Boolean = true,
)

/** Zustand des Dashboards, wie ihn das Handy anzeigt. */
@Serializable
data class RemoteState(
    val name: String = "",
    val title: String? = null,
    val artist: String? = null,
    val app: String? = null,
    val playing: Boolean = false,
    val volume: Int = 0,
    val alarms: List<RemoteAlarm> = emptyList(),
    val timers: List<RemoteTimer> = emptyList(),
    val shopping: List<RemoteItem> = emptyList(),
    val alarmSettings: RemoteAlarmSettings = RemoteAlarmSettings(),
    val sleepTimerEndsAt: Long = 0,
    val ringing: Boolean = false,
    val message: String? = null,
)

@Serializable
data class PairRequest(val name: String, val pin: String)

@Serializable
data class PairResponse(val code: String, val name: String, val mode: String = "")
