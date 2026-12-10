package com.aether.home.core.connectors

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * ═══════════════════════════════════════════════════════════════════════════════════════
 *  MANIFEST-SYSTEM FÜR KONNEKTOREN
 * ═══════════════════════════════════════════════════════════════════════════════════════
 *  Jeder Konnektor ist eine Datei `manifest.json` (siehe /store/connectors/<name>/).
 *  Sie beschreibt Name, Version, Kategorie, Suchbegriffe, Einstellungen und vor allem die
 *  AKTIONEN. Aktionen sind deklarativ: Sie sagen nur, WELCHER eingebaute Handler-Typ mit
 *  WELCHEN Vorlagen ausgeführt wird:
 *
 *    "intent"  – Android-Intent aus Vorlagen bauen (WhatsApp, Messenger, E-Mail, Apps …)
 *    "http"    – HTTP-Aufruf an erlaubte Hosts (Smart Home, z. B. Home Assistant)
 *    "builtin" – eine in der App eingebaute Fähigkeit (Wetter, Kalender, Bildersuche …)
 *
 *  Dadurch kann ein Konnektor-Update NEUE Aktionen mitbringen, ohne dass die App neu
 *  gebaut werden muss – solange sie vorhandene Handler-Typen nutzen. Verlangt eine Aktion
 *  einen Handler, den die installierte App nicht kennt, wird sie als „benötigt App-Update“
 *  markiert statt abzustürzen (siehe [ManifestCompatibility]).
 * ═══════════════════════════════════════════════════════════════════════════════════════
 */

@Serializable
data class ConnectorManifest(
    val schemaVersion: Int = 1,
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val category: String,
    val description: String = "",
    val author: String = "",
    /** Symbolischer Icon-Name, z. B. "chat", "mail", "lightbulb" – die App bildet ihn auf echte Icons ab. */
    val icon: String = "extension",
    /** Suchbegriffe für den Store („nachrichten“ findet WhatsApp und Messenger). */
    val tags: List<String> = emptyList(),
    /** Mindest-versionCode der App (für neue Handler-Typen). */
    val minAppVersionCode: Int = 0,
    /** Symbolische Berechtigungen: contacts, calendar, images, camera, overlay, notifications. */
    val permissions: List<String> = emptyList(),
    val requiresApps: List<RequiredApp> = emptyList(),
    val network: NetworkPolicy = NetworkPolicy(),
    val settings: List<ConnectorSetting> = emptyList(),
    val actions: List<ConnectorAction>,
    val changelog: List<String> = emptyList(),
) {
    val categoryEnum: ConnectorCategory get() = ConnectorCategory.fromId(category)
    fun action(id: String): ConnectorAction? = actions.firstOrNull { it.id == id }
}

@Serializable
data class RequiredApp(
    @SerialName("package") val packageName: String,
    val label: String,
    val optional: Boolean = true,
)

/** Netzwerk-Regeln eines Konnektors: Er darf NUR diese Ziele ansprechen. */
@Serializable
data class NetworkPolicy(
    val allowedHosts: List<String> = emptyList(),
    /** Host aus einer Einstellung (z. B. Home-Assistant-Adresse) ist erlaubt. */
    val allowUserHost: Boolean = false,
    /** Unverschlüsseltes HTTP nur zu lokalen Adressen (192.168.x.x, *.local) erlaubt. */
    val allowLocalNetwork: Boolean = false,
)

@Serializable
enum class SettingType {
    @SerialName("text") TEXT,
    @SerialName("url") URL,
    @SerialName("secret") SECRET,
    @SerialName("number") NUMBER,
    @SerialName("boolean") BOOLEAN,
    @SerialName("choice") CHOICE,
    @SerialName("phone") PHONE,
}

@Serializable
data class SettingOption(val value: String, val label: String)

@Serializable
data class ConnectorSetting(
    val key: String,
    val label: String,
    val type: SettingType = SettingType.TEXT,
    val description: String = "",
    val default: String = "",
    val options: List<SettingOption> = emptyList(),
    val required: Boolean = false,
    /** Ab welcher Einstellungs-Stufe die Option sichtbar ist (0 = Einfach … 3 = Experte). */
    val minLevel: Int = 0,
)

@Serializable
enum class ActionRisk {
    /** Nur lesen/abfragen, Medien steuern. */
    @SerialName("low") LOW,
    /** Verändert etwas im Haus/auf dem Gerät (Licht, Heizung, App starten, Termin-Entwurf). */
    @SerialName("medium") MEDIUM,
    /** Kommuniziert nach außen (Nachrichten, E-Mails). */
    @SerialName("high") HIGH,
}

@Serializable
enum class ParamType {
    @SerialName("text") TEXT,
    @SerialName("number") NUMBER,
    @SerialName("phone") PHONE,
    @SerialName("contact") CONTACT,
    @SerialName("email") EMAIL,
    @SerialName("datetime") DATETIME,
    @SerialName("attachments") ATTACHMENTS,
    @SerialName("app") APP,
    @SerialName("choice") CHOICE,
}

@Serializable
data class ActionParam(
    val name: String,
    val label: String,
    val type: ParamType = ParamType.TEXT,
    val required: Boolean = false,
    val default: String? = null,
    val options: List<SettingOption> = emptyList(),
)

@Serializable
data class ConnectorAction(
    val id: String,
    val title: String,
    val description: String = "",
    val icon: String? = null,
    val risk: ActionRisk = ActionRisk.LOW,
    /** Sprach-/Textmuster mit Platzhaltern, z. B. "schreib {contact} per whatsapp {text}". */
    val utterances: List<String> = emptyList(),
    val params: List<ActionParam> = emptyList(),
    val handler: ActionHandler,
    /** Antwort-Vorlage nach erfolgreicher Ausführung, z. B. "Licht ist an." */
    val response: String? = null,
    /** Konnektor-Version, mit der die Aktion kam (für „Neu“-Hinweise). */
    val since: String? = null,
)

@Serializable
data class ActionHandler(
    val type: String,
    val intent: IntentSpec? = null,
    val http: HttpSpec? = null,
    val builtin: String? = null,
    /** Zusätzliche, Handler-spezifische Argumente (Vorlagen erlaubt). */
    val args: Map<String, String> = emptyMap(),
)

@Serializable
data class IntentSpec(
    val action: String,
    val data: String? = null,
    val type: String? = null,
    @SerialName("package") val packageName: String? = null,
    val extras: Map<String, String> = emptyMap(),
    val categories: List<String> = emptyList(),
    /** Auswahl-Dialog anzeigen, falls mehrere Apps passen. */
    val chooser: Boolean = false,
    val chooserTitle: String? = null,
    /** Wird versucht, wenn die Ziel-App fehlt (z. B. Web-Link statt WhatsApp-App). */
    val fallback: IntentSpec? = null,
)

@Serializable
data class HttpSpec(
    val method: String = "GET",
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val contentType: String = "application/json",
    /** Werte aus der JSON-Antwort für die Antwort-Vorlage: Name -> Pfad ("attributes.temperature"). */
    val extract: Map<String, String> = emptyMap(),
)

/** Store-Index (eine Datei listet alle Konnektoren mit Kurzinfos + Prüfsumme des Manifests). */
@Serializable
data class StoreIndex(
    val schemaVersion: Int = 1,
    val generated: String = "",
    val connectors: List<StoreEntry>,
)

@Serializable
data class StoreEntry(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val category: String,
    val description: String = "",
    val icon: String = "extension",
    val tags: List<String> = emptyList(),
    /** Pfad relativ zur Index-Datei oder absolute HTTPS-URL. */
    val manifest: String,
    val sha256: String = "",
    val minAppVersionCode: Int = 0,
    val actions: List<String> = emptyList(),
)

class ManifestException(message: String) : Exception(message)

object ManifestParser {

    val json = Json {
        ignoreUnknownKeys = true // neuere Manifeste dürfen Felder enthalten, die diese App noch nicht kennt
        isLenient = false
        explicitNulls = false
        encodeDefaults = true
        prettyPrint = false
    }

    const val SUPPORTED_SCHEMA = 1
    private val idPattern = Regex("^[a-z0-9]+(\\.[a-z0-9_-]+)+$")
    private val keyPattern = Regex("^[a-z][a-z0-9_]*$")

    fun parseManifest(text: String): ConnectorManifest {
        val m = try {
            json.decodeFromString(ConnectorManifest.serializer(), text)
        } catch (e: Exception) {
            throw ManifestException("Manifest unlesbar: ${e.message?.lineSequence()?.firstOrNull()}")
        }
        validate(m)
        return m
    }

    fun parseIndex(text: String): StoreIndex = try {
        json.decodeFromString(StoreIndex.serializer(), text)
    } catch (e: Exception) {
        throw ManifestException("Store-Index unlesbar: ${e.message?.lineSequence()?.firstOrNull()}")
    }

    fun encodeManifest(m: ConnectorManifest): String = json.encodeToString(ConnectorManifest.serializer(), m)

    /** Prüft Pflichtfelder und Sicherheitsregeln. Wirft [ManifestException] mit verständlicher Meldung. */
    fun validate(m: ConnectorManifest) {
        fun fail(msg: String): Nothing = throw ManifestException("${m.id}: $msg")
        if (m.schemaVersion > SUPPORTED_SCHEMA) fail("Manifest-Schema ${m.schemaVersion} ist neuer als diese App (${SUPPORTED_SCHEMA})")
        if (!idPattern.matches(m.id)) fail("ungültige ID (erwartet z. B. „aether.wetter“)")
        if (m.name.isBlank()) fail("Name fehlt")
        if (m.versionCode < 1) fail("versionCode muss ≥ 1 sein")
        if (SemVer.parse(m.version) == null) fail("Version „${m.version}“ ist keine gültige Versionsnummer")
        if (m.actions.isEmpty()) fail("keine Aktionen definiert")
        m.actions.groupBy { it.id }.filter { it.value.size > 1 }.keys.firstOrNull()?.let { fail("Aktion „$it“ doppelt") }
        m.settings.groupBy { it.key }.filter { it.value.size > 1 }.keys.firstOrNull()?.let { fail("Einstellung „$it“ doppelt") }
        m.settings.forEach { s -> if (!keyPattern.matches(s.key)) fail("ungültiger Einstellungs-Schlüssel „${s.key}“") }
        m.actions.forEach { a ->
            if (!keyPattern.matches(a.id)) fail("ungültige Aktions-ID „${a.id}“")
            when (a.handler.type) {
                HandlerTypes.INTENT -> if (a.handler.intent == null) fail("Aktion „${a.id}“: intent fehlt")
                HandlerTypes.HTTP -> {
                    val http = a.handler.http ?: fail("Aktion „${a.id}“: http fehlt")
                    if (!m.network.allowUserHost && m.network.allowedHosts.isEmpty()) fail("Aktion „${a.id}“: HTTP ohne erlaubte Hosts")
                    if (!http.url.startsWith("https://") && !http.url.startsWith("{")) fail("Aktion „${a.id}“: nur HTTPS-URLs oder Einstellungs-Adresse erlaubt")
                }
                HandlerTypes.BUILTIN -> if (a.handler.builtin.isNullOrBlank()) fail("Aktion „${a.id}“: builtin fehlt")
                else -> Unit // unbekannter Typ: kein Fehler, sondern „benötigt App-Update“
            }
            a.params.forEach { p -> if (!keyPattern.matches(p.name)) fail("Aktion „${a.id}“: ungültiger Parameter „${p.name}“") }
        }
    }
}

object HandlerTypes {
    const val INTENT = "intent"
    const val HTTP = "http"
    const val BUILTIN = "builtin"
}

/** Was die installierte App kann – damit neue Manifeste sauber eingeordnet werden. */
data class AppCapabilities(
    val appVersionCode: Int,
    val handlerTypes: Set<String>,
    val builtins: Set<String>,
)

object ManifestCompatibility {
    /** Grund, warum eine Aktion (noch) nicht ausführbar ist – oder null, wenn alles passt. */
    fun unsupportedReason(m: ConnectorManifest, a: ConnectorAction, caps: AppCapabilities): String? = when {
        m.minAppVersionCode > caps.appVersionCode -> "benötigt eine neuere App-Version"
        a.handler.type !in caps.handlerTypes -> "Handler „${a.handler.type}“ benötigt ein App-Update"
        a.handler.type == HandlerTypes.BUILTIN && a.handler.builtin !in caps.builtins ->
            "Fähigkeit „${a.handler.builtin}“ benötigt ein App-Update"
        else -> null
    }

    fun supportedActions(m: ConnectorManifest, caps: AppCapabilities): List<ConnectorAction> =
        m.actions.filter { unsupportedReason(m, it, caps) == null }
}
