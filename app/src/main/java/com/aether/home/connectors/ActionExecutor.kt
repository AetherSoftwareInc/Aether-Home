package com.aether.home.connectors

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.aether.home.core.connectors.ActionParam
import com.aether.home.core.connectors.ConnectorAction
import com.aether.home.core.connectors.HandlerTypes
import com.aether.home.core.connectors.IntentSpec
import com.aether.home.core.connectors.ParamType
import com.aether.home.core.connectors.Templates
import com.aether.home.core.settings.DetailLevel
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import com.aether.home.media.ImageHit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI

/** Ergebnis einer Konnektor-Aktion – die UI zeigt jeden Fall verständlich an. */
sealed interface ActionResult {
    data class Done(
        val message: String,
        val images: List<ImageHit> = emptyList(),
        val lines: List<String> = emptyList(),
        /** Große Antwort-Karte fürs Dashboard (Wetter, Liste, ÖPNV …). */
        val card: com.aether.home.core.cards.AnswerCard? = null,
        /** Wurde bereits Satz für Satz vorgelesen (Streaming) – nicht noch einmal sprechen. */
        val spoken: Boolean = false,
    ) : ActionResult
    data class Failed(val message: String) : ActionResult
    /** Es fehlen Angaben (z. B. „An wen?“). [known] enthält die bereits erkannten Werte. */
    data class NeedsInput(val missing: List<ActionParam>, val known: Map<String, String>, val message: String) : ActionResult
    /** Android-Berechtigung fehlt; nach Freigabe kann die Aktion wiederholt werden. */
    data class NeedsPermission(val permission: String, val message: String) : ActionResult
    /** Konnektor muss eingerichtet werden (Adresse, Token …). */
    data class NeedsSetup(val connectorId: String, val message: String) : ActionResult
}

/** Kontext, den eingebaute Fähigkeiten bekommen. */
data class ActionCall(
    val connector: InstalledConnector,
    val action: ConnectorAction,
    /** Parameter + gerenderte Handler-Argumente + Einstellungen („setting.x“). */
    val values: Map<String, String>,
    val detail: DetailLevel,
) {
    fun arg(name: String): String = values[name].orEmpty()
}

/**
 * Führt Manifest-Aktionen aus. Sicherheitsregeln:
 *  - HTTP nur zu Hosts aus dem Manifest bzw. der vom Nutzer eingetragenen Adresse; http:// nur im Heimnetz.
 *  - Nachrichten/E-Mails werden nur VORBEREITET, gesendet wird in der Ziel-App durch den Nutzer.
 *  - Ob überhaupt ohne Rückfrage ausgeführt wird, entscheidet vorher ActionPolicy (AssistantViewModel).
 */
class ActionExecutor(
    private val context: Context,
    private val repo: ConnectorRepository,
    private val http: HttpClient,
    private val contacts: ContactResolver,
    private val builtins: Builtins,
) {

    suspend fun execute(connectorId: String, actionId: String, params: Map<String, String>, detail: DetailLevel): ActionResult {
        val c = repo.get(connectorId) ?: return ActionResult.Failed("Der Konnektor ist nicht installiert.")
        if (!c.state.enabled) return ActionResult.Failed("„${c.manifest.name}“ ist deaktiviert – im Store aktivieren.")
        val action = c.manifest.action(actionId) ?: return ActionResult.Failed("Diese Aktion gibt es in „${c.manifest.name}“ nicht mehr.")
        repo.unsupportedReason(c, action)?.let { return ActionResult.Failed("„${action.title}“ $it.") }

        // 1. Werte zusammenstellen: Standardwerte < erkannte Parameter, plus Einstellungen
        val values = HashMap<String, String>()
        values += c.settingValues()
        action.params.forEach { p -> p.default?.let { values[p.name] = it } }
        params.forEach { (k, v) -> if (v.isNotBlank()) values[k] = v.trim() }

        // 2. Pflichtangaben prüfen
        val missing = action.params.filter { it.required && values[it.name].isNullOrBlank() }
        if (missing.isNotEmpty()) {
            return ActionResult.NeedsInput(missing, params, "Für „${action.title}“ fehlt noch: ${missing.joinToString { it.label }}")
        }

        // 3. Typen auflösen (Kontaktname -> Nummer/Adresse)
        for (p in action.params) {
            val v = values[p.name] ?: continue
            when (p.type) {
                ParamType.CONTACT, ParamType.PHONE -> if (!ContactResolver.looksLikePhone(v)) {
                    if (!contacts.hasPermission()) return ActionResult.NeedsPermission(Manifest.permission.READ_CONTACTS, "Um „$v“ zu finden, brauche ich Zugriff auf deine Kontakte.")
                    values[p.name] = contacts.phone(v) ?: return ActionResult.Failed("Ich finde keinen Kontakt „$v“ mit Telefonnummer.")
                    values[p.name + "_name"] = v
                }
                ParamType.EMAIL -> if (!ContactResolver.looksLikeEmail(v)) {
                    if (!contacts.hasPermission()) return ActionResult.NeedsPermission(Manifest.permission.READ_CONTACTS, "Um „$v“ zu finden, brauche ich Zugriff auf deine Kontakte.")
                    values[p.name] = contacts.email(v) ?: return ActionResult.Failed("Ich finde keine E-Mail-Adresse für „$v“.")
                    values[p.name + "_name"] = v
                }
                else -> Unit
            }
        }

        // 4. Handler-Argumente (Vorlagen) rendern
        action.handler.args.forEach { (k, t) -> values[k] = Templates.render(t, values).text }

        val result = when (action.handler.type) {
            HandlerTypes.INTENT -> runIntent(c, action, action.handler.intent!!, values)
            HandlerTypes.HTTP -> runHttp(c, action, values)
            HandlerTypes.BUILTIN -> builtins.run(action.handler.builtin!!, ActionCall(c, action, values, detail))
            else -> ActionResult.Failed("„${action.title}“ benötigt ein App-Update.")
        }
        if (result is ActionResult.Done && c.state.newActions.contains(action.id)) repo.markActionsSeen(c.id)
        return result
    }

    // ─────────────────────────────── Intent ───────────────────────────────

    private fun buildIntent(spec: IntentSpec, values: Map<String, String>): Pair<Intent, List<String>> {
        val missing = mutableListOf<String>()
        fun r(t: String?): String? = t?.let { val x = Templates.render(it, values); missing += x.missing; x.text }
        val intent = Intent(spec.action)
        val data = r(spec.data)?.takeIf { it.isNotBlank() }
        val type = r(spec.type)?.takeIf { it.isNotBlank() }
        when {
            data != null && type != null -> intent.setDataAndType(Uri.parse(data), type)
            data != null -> intent.data = Uri.parse(data)
            type != null -> intent.type = type
        }
        r(spec.packageName)?.takeIf { it.isNotBlank() }?.let { intent.setPackage(it) }
        spec.categories.forEach { intent.addCategory(it) }
        spec.extras.forEach { (k, v) -> r(v)?.let { if (it.isNotEmpty()) intent.putExtra(k, it) } }
        val final = if (spec.chooser) Intent.createChooser(intent, r(spec.chooserTitle) ?: "Öffnen mit …") else intent
        final.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return final to missing.distinct()
    }

    private fun runIntent(c: InstalledConnector, action: ConnectorAction, spec: IntentSpec, values: Map<String, String>): ActionResult {
        var current: IntentSpec? = spec
        var lastError = "Keine passende App gefunden."
        while (current != null) {
            val (intent, missing) = buildIntent(current, values)
            if (missing.isEmpty()) {
                try {
                    context.startActivity(intent)
                    return ActionResult.Done(response(action, values) ?: "${action.title}: erledigt.")
                } catch (e: ActivityNotFoundException) {
                    lastError = "Die App für „${action.title}“ ist nicht installiert."
                } catch (e: SecurityException) {
                    lastError = "Android hat das Öffnen verhindert."
                }
            } else {
                lastError = if (missing.any { it.startsWith("setting.") }) "Bitte zuerst „${c.manifest.name}“ einrichten." else "Es fehlen Angaben: ${missing.joinToString()}"
            }
            current = current.fallback
        }
        return ActionResult.Failed(lastError)
    }

    // ──────────────────────────────── HTTP ────────────────────────────────

    private suspend fun runHttp(c: InstalledConnector, action: ConnectorAction, values: MutableMap<String, String>): ActionResult {
        val spec = action.handler.http!!
        val url = Templates.render(spec.url, values)
        val headers = spec.headers.mapValues { Templates.render(it.value, values) }
        val body = spec.body?.let { Templates.render(it, values) }
        val missingSettings = (url.missing + headers.values.flatMap { it.missing } + body?.missing.orEmpty()).filter { it.startsWith("setting.") }.distinct()
        if (missingSettings.isNotEmpty()) {
            val labels = missingSettings.mapNotNull { k -> c.manifest.settings.firstOrNull { "setting.${it.key}" == k }?.label }
            return ActionResult.NeedsSetup(c.id, "Bitte in „${c.manifest.name}“ eintragen: ${labels.joinToString()}")
        }
        val host = runCatching { URI(url.text).host }.getOrNull()?.lowercase()
            ?: return ActionResult.NeedsSetup(c.id, "Die Adresse in „${c.manifest.name}“ ist ungültig.")
        val userHosts = if (c.manifest.network.allowUserHost) {
            c.manifest.settings.filter { it.type == com.aether.home.core.connectors.SettingType.URL }
                .mapNotNull { runCatching { URI(c.setting(it.key)).host?.lowercase() }.getOrNull() }
        } else emptyList()
        if (host !in c.manifest.network.allowedHosts.map { it.lowercase() } && host !in userHosts) {
            return ActionResult.Failed("Sicherheitssperre: „${c.manifest.name}“ darf $host nicht ansprechen.")
        }
        val r = http.send(spec.method, url.text, headers.mapValues { it.value.text }, body?.text, spec.contentType, allowLocalHttp = c.manifest.network.allowLocalNetwork)
        return when (r) {
            is NetResult.Err -> ActionResult.Failed("${c.manifest.name} nicht erreichbar: ${r.detail ?: r.error.userMessage()}")
            is NetResult.Ok -> when (r.value.code) {
                in 200..299 -> {
                    if (spec.extract.isNotEmpty()) {
                        val root = runCatching { com.aether.home.core.connectors.ManifestParser.json.parseToJsonElement(r.value.body) }.getOrNull()
                        spec.extract.forEach { (name, path) -> jsonPath(root, path)?.let { values[name] = it } }
                    }
                    ActionResult.Done(response(action, values) ?: "${action.title}: erledigt.")
                }
                401, 403 -> ActionResult.NeedsSetup(c.id, "Zugriff verweigert – bitte den Zugangsschlüssel (Token) in „${c.manifest.name}“ prüfen.")
                404 -> ActionResult.Failed("Gerät nicht gefunden – prüfe die Raum-Zuordnung in „${c.manifest.name}“.")
                else -> ActionResult.Failed("${c.manifest.name} meldet Fehler ${r.value.code}.")
            }
        }
    }

    private fun jsonPath(root: JsonElement?, path: String): String? {
        var cur: JsonElement? = root
        for (part in path.split('.')) {
            cur = when (val e = cur) {
                is JsonObject -> e[part]
                is JsonArray -> part.toIntOrNull()?.let { e.getOrNull(it) }
                else -> null
            }
        }
        return when (val e = cur) {
            null, JsonNull -> null
            is JsonPrimitive -> e.contentOrNull
            else -> e.toString()
        }
    }

    private fun response(action: ConnectorAction, values: Map<String, String>): String? =
        action.response?.let { Templates.render(it, values).text.trim() }?.takeIf { it.isNotBlank() }
}
