package com.aether.home.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aether.home.connectors.ActionResult
import com.aether.home.connectors.ConnectorEvent
import com.aether.home.core.connectors.ActionParam
import com.aether.home.core.connectors.ActionRisk
import com.aether.home.core.moderation.ModerationVerdict
import com.aether.home.core.settings.ActionDecision
import com.aether.home.core.settings.ActionPolicy
import com.aether.home.core.settings.Proactivity
import com.aether.home.di.AppContainer
import com.aether.home.household.HouseholdAssistant
import com.aether.home.household.HouseholdNotifications
import com.aether.home.household.RingKind
import android.Manifest
import android.os.Build
import com.aether.home.voice.wakeword.CaptureResult
import com.aether.home.voice.wakeword.describe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AssistantStatus { IDLE, LISTENING, THINKING, SPEAKING }

/** Erkannte Konnektor-Aktion, die auf Bestätigung wartet. */
data class PendingAction(
    val connectorId: String,
    val actionId: String,
    val connectorName: String,
    val actionTitle: String,
    val icon: String?,
    val risk: ActionRisk,
    val params: Map<String, String>,
    val summary: String,
)

/** Berechtigung, die für eine Aktion nötig ist – nach Freigabe wird die Aktion wiederholt. */
data class PermissionRequest(val permission: String, val reason: String, val retry: PendingAction?)

/**
 * Ablauf einer Anfrage:
 *   Eingabe -> Moderation -> (Rückfrage beantwortet?) -> Konnektor-Befehl? -> AssistantBrain
 *   Konnektor-Befehle: ActionPolicy entscheidet je nach Automatisierungsstufe und Risiko,
 *   ob sofort ausgeführt oder erst bestätigt wird. Nachrichten/E-Mails IMMER mit Bestätigung.
 */
class AssistantViewModel(private val c: AppContainer) : ViewModel() {

    private var nextId = 1L
    private val _messages = MutableStateFlow(
        listOf(ChatMessage(0, ChatMessage.Role.AETHER, "Hallo, ich bin Aether. Schreib mir oder sag „Aether“.")),
    )
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _status = MutableStateFlow(AssistantStatus.IDLE)
    val status: StateFlow<AssistantStatus> = _status.asStateFlow()

    private val _pending = MutableStateFlow<PendingAction?>(null)
    val pending: StateFlow<PendingAction?> = _pending.asStateFlow()

    private val _permission = MutableStateFlow<PermissionRequest?>(null)
    val permission: StateFlow<PermissionRequest?> = _permission.asStateFlow()

    /** Offene Rückfrage („An wen?“): die nächste Eingabe füllt diesen Parameter. */
    private var awaiting: Triple<PendingAction, ActionParam, List<ActionParam>>? = null

    private var job: Job? = null
    private var notificationsAsked = false

    init {
        viewModelScope.launch {
            c.wakeWord.events.collect { event ->
                c.idle.onUserActivity() // beendet ggf. den Bildschirmschoner
                c.presence.onUserActivity()
                val command = event.command
                if (command != null) submit(command) else startVoiceInput()
            }
        }
        viewModelScope.launch {
            c.voice.speaking.collect { speaking ->
                if (speaking) _status.value = AssistantStatus.SPEAKING
                else if (_status.value == AssistantStatus.SPEAKING) _status.value = AssistantStatus.IDLE
            }
        }
        // Klingelt etwas, zeigt der Chat es an; Erinnerungen werden zusätzlich vorgelesen.
        viewModelScope.launch {
            var seen = emptySet<String>()
            c.household.ringing.collect { list ->
                list.filter { it.id + it.sinceMs !in seen }.forEach { r ->
                    c.idle.onUserActivity()
                    append(ChatMessage.Role.NOTICE, "${r.title}: ${r.text}")
                    if (r.kind == RingKind.REMINDER) speak("Erinnerung: ${r.text}")
                }
                seen = list.map { it.id + it.sinceMs }.toSet()
            }
        }
        // Konnektor-Updates melden („Neu: …“) – je nach Proaktivität.
        viewModelScope.launch {
            c.connectors.events.collect { e ->
                val proactivity = c.settings.current().proactivity
                when (e) {
                    is ConnectorEvent.Updated -> if (proactivity != Proactivity.RESERVED) {
                        val examples = e.newActions.mapNotNull { it.utterances.firstOrNull() }.take(2)
                        append(
                            ChatMessage.Role.NOTICE,
                            "„${e.name}“ wurde auf ${e.version} aktualisiert. ${e.summary}" +
                                if (examples.isNotEmpty() && proactivity == Proactivity.PROACTIVE) " Probier z. B.: „${examples.joinToString("“, „") { cleanExample(it) }}“." else "",
                        )
                    }
                    is ConnectorEvent.Installed -> if (proactivity == Proactivity.PROACTIVE) append(ChatMessage.Role.NOTICE, "„${e.name}“ ist installiert und einsatzbereit.")
                    is ConnectorEvent.Failed -> append(ChatMessage.Role.NOTICE, "„${e.name}“: ${e.reason}")
                }
            }
        }
    }

    private fun cleanExample(u: String) = u.replace(Regex("[\\[\\]()]"), "").replace(Regex("\\|[^ ]*"), "").replace(Regex("\\{(\\w+)}"), "…")

    fun submit(text: String) {
        val clean = text.trim().take(MAX_INPUT)
        if (clean.isEmpty()) return

        val verdict = c.moderation.checkUserInput(clean)
        if (verdict is ModerationVerdict.Blocked) {
            // Der beanstandete Text wird bewusst NICHT angezeigt oder weitergegeben.
            append(ChatMessage.Role.NOTICE, verdict.userMessage)
            return
        }
        append(ChatMessage.Role.USER, clean)
        c.voice.stop()

        job?.cancel()
        job = viewModelScope.launch {
            _status.value = AssistantStatus.THINKING
            try {
                if (handleAwaiting(clean)) return@launch
                c.householdAssistant.handle(clean)?.let { r -> replyHousehold(r); return@launch }
                if (cancelWords.any { clean.equals(it, ignoreCase = true) } && _pending.value != null) {
                    cancelPending(); return@launch
                }
                if (confirmWords.any { clean.equals(it, ignoreCase = true) } && _pending.value != null) {
                    confirmPending(); return@launch
                }
                if (handleConnectorCommand(clean)) return@launch
                val reply = c.brain.reply(clean, _messages.value)
                reply(reply)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reply("Entschuldige, dabei ist ein Fehler aufgetreten.")
            } finally {
                if (_status.value == AssistantStatus.THINKING) _status.value = AssistantStatus.IDLE
            }
        }
    }

    private suspend fun replyHousehold(r: HouseholdAssistant.Reply) {
        _messages.update { (it + ChatMessage(nextId++, ChatMessage.Role.AETHER, r.text, r.lines)).takeLast(MAX_HISTORY) }
        _status.value = AssistantStatus.IDLE
        speak(r.text + if (r.lines.isNotEmpty() && r.lines.size <= 6) " " + r.lines.joinToString(". ") else "")
        if (r.wantsNotifications && !notificationsAsked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !HouseholdNotifications.canPost(c.appContext)) {
            notificationsAsked = true
            val msg = "Damit es auch klingelt, wenn Aether im Hintergrund ist, brauche ich die Freigabe für Benachrichtigungen."
            _permission.value = PermissionRequest(Manifest.permission.POST_NOTIFICATIONS, msg, null)
            append(ChatMessage.Role.NOTICE, msg, ChatAction("Erlauben", ChatAction.Kind.GRANT_PERMISSION, Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    /** true, wenn die Eingabe ein Konnektor-Befehl war (ausgeführt oder zur Bestätigung vorgelegt). */
    private suspend fun handleConnectorCommand(text: String): Boolean {
        val match = c.connectors.match(text) ?: return false
        if (match.confidence < MIN_CONFIDENCE) return false
        val connector = c.connectors.get(match.connectorId) ?: return false
        val action = connector.manifest.action(match.actionId) ?: return false
        val p = PendingAction(
            connector.id, action.id, connector.manifest.name, action.title, action.icon ?: connector.manifest.icon, action.risk,
            match.params, describe(action.title, match.params),
        )
        when (ActionPolicy.decide(c.settings.current().automationLevel, action.risk)) {
            ActionDecision.EXECUTE -> run(p)
            ActionDecision.CONFIRM -> {
                _pending.value = p
                reply("${p.actionTitle}${if (p.params.isNotEmpty()) " – ${p.summary}" else ""}. Soll ich das ausführen?", speak = true)
            }
            ActionDecision.BLOCKED -> reply(
                "Das könnte „${connector.manifest.name}“ erledigen, aber die Automatisierung ist ausgeschaltet. Du kannst sie unter Einstellungen → Bedienung einschalten.",
            )
        }
        return true
    }

    private fun describe(title: String, params: Map<String, String>) =
        params.entries.joinToString(", ") { (k, v) -> "${labelFor(k)}: $v" }.ifBlank { title }

    private fun labelFor(key: String) = when (key) {
        "contact", "to" -> "an"; "text" -> "Text"; "room" -> "Raum"; "query" -> "Suche"; "temperature" -> "Temperatur"
        "brightness" -> "Helligkeit"; "app" -> "App"; "place" -> "Ort"; "subject" -> "Betreff"; else -> key
    }

    fun confirmPending() {
        val p = _pending.value ?: return
        _pending.value = null
        job?.cancel()
        job = viewModelScope.launch { run(p) }
    }

    fun cancelPending() {
        if (_pending.value == null) return
        _pending.value = null
        viewModelScope.launch { reply("Okay, abgebrochen.") }
    }

    private suspend fun run(p: PendingAction) {
        _status.value = AssistantStatus.THINKING
        val detail = c.settings.current().detailLevel
        when (val r = c.executor.execute(p.connectorId, p.actionId, p.params, detail)) {
            is ActionResult.Done -> {
                _messages.update { (it + ChatMessage(nextId++, ChatMessage.Role.AETHER, r.message, r.lines, r.images)).takeLast(MAX_HISTORY) }
                speak(r.message + if (r.lines.isNotEmpty() && detail.ordinal >= 1) " " + r.lines.take(4).joinToString(". ") else "")
            }
            is ActionResult.Failed -> reply(r.message)
            is ActionResult.NeedsInput -> {
                val first = r.missing.first()
                awaiting = Triple(p.copy(params = r.known), first, r.missing.drop(1))
                reply(question(first))
            }
            is ActionResult.NeedsPermission -> {
                _permission.value = PermissionRequest(r.permission, r.message, p)
                append(ChatMessage.Role.NOTICE, r.message, ChatAction("Zugriff erlauben", ChatAction.Kind.GRANT_PERMISSION, r.permission))
            }
            is ActionResult.NeedsSetup -> append(ChatMessage.Role.NOTICE, r.message, ChatAction("Einrichten", ChatAction.Kind.OPEN_CONNECTOR, r.connectorId))
        }
        _status.value = AssistantStatus.IDLE
    }

    private fun question(p: ActionParam) = when (p.name) {
        "contact", "to" -> "An wen?"
        "text" -> "Was soll ich schreiben?"
        "query" -> "Wonach soll ich suchen?"
        "app" -> "Welche App?"
        "place" -> "Für welchen Ort?"
        "temperature" -> "Auf wie viel Grad?"
        "brightness" -> "Auf wie viel Prozent?"
        else -> "${p.label}?"
    }

    private suspend fun handleAwaiting(answer: String): Boolean {
        val (p, param, rest) = awaiting ?: return false
        awaiting = null
        if (cancelWords.any { answer.equals(it, ignoreCase = true) }) {
            reply("Okay, abgebrochen."); return true
        }
        val updated = p.copy(params = p.params + (param.name to answer), summary = describe(p.actionTitle, p.params + (param.name to answer)))
        if (rest.isNotEmpty()) {
            awaiting = Triple(updated, rest.first(), rest.drop(1))
            reply(question(rest.first()))
            return true
        }
        // Erneut nach Richtlinie: hohe Risiken werden vor dem Ausführen bestätigt.
        if (ActionPolicy.decide(c.settings.current().automationLevel, p.risk) == ActionDecision.EXECUTE) {
            run(updated)
        } else {
            _pending.value = updated
            reply("${updated.actionTitle} – ${updated.summary}. Soll ich das ausführen?")
        }
        return true
    }

    /** Nach erteilter (oder verweigerter) Berechtigung. */
    fun onPermissionResult(granted: Boolean) {
        val req = _permission.value ?: return
        _permission.value = null
        c.wakeWord.refreshPermission()
        if (granted && req.retry != null) {
            job?.cancel()
            job = viewModelScope.launch { run(req.retry) }
        } else if (!granted) {
            append(ChatMessage.Role.NOTICE, "Ohne diese Freigabe kann ich das leider nicht. Du kannst sie jederzeit unter Einstellungen → Berechtigungen erteilen.")
        }
    }

    fun requestPermissionAgain(permission: String) {
        if (_permission.value == null) _permission.value = PermissionRequest(permission, "", null)
    }

    fun clearPermissionRequest() {
        _permission.value = null
    }

    /** Direkt aus dem Store ausgelöste Aktion (ohne Spracherkennung). */
    fun runFromStore(connectorId: String, actionId: String, params: Map<String, String>) {
        val conn = c.connectors.get(connectorId) ?: return
        val a = conn.manifest.action(actionId) ?: return
        append(ChatMessage.Role.USER, "${conn.manifest.name}: ${a.title}")
        job?.cancel()
        job = viewModelScope.launch {
            run(PendingAction(connectorId, actionId, conn.manifest.name, a.title, a.icon, a.risk, params, describe(a.title, params)))
        }
    }

    private suspend fun reply(text: String, speak: Boolean = true) {
        val safe = when (c.moderation.checkAssistantOutput(text)) {
            is ModerationVerdict.Blocked -> "Diese Antwort wurde vom Inhaltsfilter zurückgehalten."
            ModerationVerdict.Allowed -> text
        }
        append(ChatMessage.Role.AETHER, safe)
        _status.value = AssistantStatus.IDLE
        if (speak) speak(safe)
    }

    private suspend fun speak(text: String) {
        if (c.settings.current().speakReplies) c.voice.say(text)
    }

    fun startVoiceInput() {
        job?.cancel()
        c.voice.stop()
        job = viewModelScope.launch {
            _status.value = AssistantStatus.LISTENING
            c.idle.hold(HOLD)
            try {
                when (val r = c.wakeWord.captureUtterance()) {
                    is CaptureResult.Heard -> {
                        _status.value = AssistantStatus.IDLE
                        submit(r.alternatives.first())
                    }
                    else -> append(ChatMessage.Role.NOTICE, r.describe())
                }
            } finally {
                c.idle.release(HOLD)
                if (_status.value == AssistantStatus.LISTENING) _status.value = AssistantStatus.IDLE
            }
        }
    }

    fun stopSpeaking() = c.voice.stop()

    private fun append(role: ChatMessage.Role, text: String, action: ChatAction? = null) {
        // Verlauf begrenzen: konstanter Speicherbedarf, auch bei langem Betrieb als Wand-Display.
        _messages.update { (it + ChatMessage(nextId++, role, text, action = action)).takeLast(MAX_HISTORY) }
    }

    companion object {
        const val MAX_INPUT = 500
        private const val MAX_HISTORY = 60
        private const val HOLD = "assistant"
        private const val MIN_CONFIDENCE = 0.3
        private val confirmWords = listOf("ja", "ja bitte", "ok", "okay", "mach", "mach das", "ausführen", "senden", "los", "jawohl", "genau")
        private val cancelWords = listOf("nein", "nein danke", "abbrechen", "stopp", "stop", "lass", "vergiss es")

        fun factory(c: AppContainer) = viewModelFactory { initializer { AssistantViewModel(c) } }
    }
}
