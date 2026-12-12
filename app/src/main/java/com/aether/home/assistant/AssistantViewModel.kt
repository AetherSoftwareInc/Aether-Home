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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withTimeoutOrNull
import com.aether.home.core.ai.ConversationEnd
import com.aether.home.core.ai.FastPath
import com.aether.home.core.media.RadioCommand
import com.aether.home.core.media.RadioParser
import com.aether.home.core.ai.FollowUpResolver
import com.aether.home.core.routines.SystemStep
import com.aether.home.core.tools.DeviceVoiceCommands
import com.aether.home.update.UpdateState
import kotlinx.coroutines.async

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

    private val _faceEnrollment = MutableStateFlow<String?>(null)
    val faceEnrollment: StateFlow<String?> = _faceEnrollment.asStateFlow()

    fun finishFaceEnrollment(saved: Boolean) {
        val name = _faceEnrollment.value ?: return
        _faceEnrollment.value = null
        if (saved) viewModelScope.launch { reply("Gesicht für $name gespeichert.") }
    }

    private val introduction = Regex(
        """(?iu)^ich (?:bin|heiße|heisse) ([\p{L}][\p{L}'’-]*(?: [\p{L}][\p{L}'’-]*){0,2})$""",
    )

    private var nextId = 1L
    private val _messages = MutableStateFlow(
        listOf(ChatMessage(0, ChatMessage.Role.AETHER, "Hallo, ich bin Aether. Schreib mir oder sprich mich mit deinem Aktivierungswort an.")),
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
    private var lastUserResolved: String? = null
    private var lastInputAt = 0L
    private var lastReply = ""
    @Volatile private var speakRepliesCache = true
    /** Zuletzt gemeldete Ausweich-Ursache (Hinweis nur beim Wechsel, nicht bei jeder Antwort). */
    private var lastFallbackNotice: String? = null
    @Volatile private var inConversation = false
    private var conversationTurns = 0
    private var awaitingRadio = false
    /** Vorgeschlagener Skill (Id) + ursprüngliche Anfrage, die danach ausgeführt wird. */
    private var awaitingSkill: Pair<String, String>? = null
    /** Restliche Teile eines Mehrfachbefehls, die auf eine Bestätigung/Rückfrage warten. */
    private var queuedParts: List<String> = emptyList()

    /** Gäste-WLAN-QR wird angezeigt. */
    private val _wifiQr = MutableStateFlow(false)
    val wifiQr: StateFlow<Boolean> = _wifiQr.asStateFlow()

    /** Gastprofil beenden: die UI fragt die Displaysperre des Geräts ab (ProfileGate). */
    private val _unlockRequest = MutableStateFlow(false)
    val unlockRequest: StateFlow<Boolean> = _unlockRequest.asStateFlow()

    private var announcedUpdateVersion: Int? = null

    init {
        viewModelScope.launch {
            combine(c.updater.downloadOffer, _status, c.settings.settings, _faceEnrollment) { offer, status, settings, face ->
                offer?.takeIf { status == AssistantStatus.IDLE && settings.betaSetupVersion > 0 && face == null }
            }.collect { version ->
                if (version != null && version != announcedUpdateVersion && _pending.value == null &&
                    awaiting == null && awaitingSkill == null && !awaitingRadio && !c.householdAssistant.isAwaiting &&
                    !c.updater.interactionBlocked && c.presence.ui.value.present && !c.presence.ui.value.sleeping
                ) {
                    announcedUpdateVersion = version
                    reply("Es ist ein Update verfügbar. Soll ich es runterladen?")
                }
            }
        }
        viewModelScope.launch {
            c.wakeWord.events.collect { event ->
                if (c.updater.interactionBlocked || _faceEnrollment.value != null) return@collect
                if (c.settings.current().betaSetupVersion == 0) return@collect
                // Barge-In per Stimme: „Aether“ während Aether spricht unterbricht sofort (abschaltbar).
                if (_status.value == AssistantStatus.SPEAKING && !c.settings.current().bargeInByVoice) return@collect
                c.idle.onUserActivity() // beendet ggf. den Bildschirmschoner
                c.presence.onUserActivity()
                val command = event.command
                if (command != null) submit(command, fromVoice = true) else startVoiceInput()
            }
        }
        // Bildanalyse: Sätze der Cloud-Antwort sofort vorlesen (Streaming-TTS), Filter wie bei der KI.
        c.vision.speaker = { sentence ->
            if (speakRepliesCache && c.moderation.checkAssistantOutput(sentence) !is ModerationVerdict.Blocked) {
                _status.value = AssistantStatus.SPEAKING
                c.voice.enqueue(sentence)
            }
        }
        viewModelScope.launch { c.settings.settings.collect { speakRepliesCache = it.speakReplies } }
        // Bild über das Teilen-Menü („Aether: Bild erklären“).
        viewModelScope.launch { c.sharedImages.collect { q -> handleSharedImage(q) } }
        // NFC-Tag gehalten → Routine starten.
        viewModelScope.launch {
            c.nfcRoutines.collect { id ->
                val r = c.routines.routines.value.firstOrNull { it.id == id && it.enabled }
                if (r != null) runRoutine(r) else append(ChatMessage.Role.NOTICE, "NFC: Die verknüpfte Routine gibt es nicht mehr.")
            }
        }
        // Radio leiser, solange Aether zuhört, nachdenkt oder spricht.
        viewModelScope.launch { _status.collect { st -> c.radio.duck(st != AssistantStatus.IDLE); c.gentleAlarm.ducked = st != AssistantStatus.IDLE } }
        // Befehle von der Handy-Fernbedienung wie gesprochen ausführen.
        viewModelScope.launch { c.remoteControl.commands.collect { submit(it, fromVoice = true) } }
        // Wecker ausgeschaltet: Guten Morgen mit Wetter und Terminen (einstellbar).
        viewModelScope.launch {
            c.household.alarmDismissed.collect {
                if (!c.alarmSettings.state.value.briefing) return@collect
                kotlinx.coroutines.delay(1_500)
                val (text, card) = c.proactive.composeBriefing()
                c.proactive.showCard(card)
                append(ChatMessage.Role.AETHER, text)
                c.voice.say(text)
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
        // Proaktiv: Morgen-Briefing, Akku-Schutz (Meldung bzw. Steckdosen-Befehl).
        viewModelScope.launch {
            c.proactive.events.collect { e ->
                when (e) {
                    is com.aether.home.system.ProactiveEvent.Say -> {
                        c.idle.onUserActivity()
                        if (e.notice) append(ChatMessage.Role.NOTICE, e.text) else append(ChatMessage.Role.AETHER, e.text)
                        e.card?.let { c.proactive.showCard(it) }
                        c.voice.say(e.text)
                    }
                    is com.aether.home.system.ProactiveEvent.Command -> runSilently(e.text)
                }
            }
        }
        // Intercom & Aether Fast Drop vom anderen Gerät.
        viewModelScope.launch {
            c.link.events.collect { e ->
                c.idle.onUserActivity()
                when (e) {
                    is com.aether.home.sync.LinkEvent.Announce -> {
                        append(ChatMessage.Role.NOTICE, "Durchsage von ${e.from}: ${e.text}")
                        c.proactive.showCard(com.aether.home.core.cards.AnswerCard.of(com.aether.home.core.cards.CardKind.INFO, "Durchsage", e.from, listOf(e.text)))
                        c.voice.say("Durchsage von ${e.from}: ${e.text}")
                    }
                    is com.aether.home.sync.LinkEvent.PairAsked -> c.voice.say("${e.name} möchte sich verbinden. Bitte auf dem Bildschirm bestätigen.")
                    is com.aether.home.sync.LinkEvent.Audio -> {
                        append(ChatMessage.Role.NOTICE, "Sprach-Durchsage von ${e.from}")
                        c.voice.stop()
                        c.radio.duck(true)
                        try { c.intercom.play(e.file) } finally { c.radio.duck(_status.value != AssistantStatus.IDLE) }
                    }
                    is com.aether.home.sync.LinkEvent.Dropped -> {
                        val item = e.item
                        append(ChatMessage.Role.NOTICE, com.aether.home.core.sync.DropLogic.describe(item) + if (item.kind != com.aether.home.core.sync.DropKind.FILE) " (in der Zwischenablage)" else "")
                        c.proactive.showCard(
                            com.aether.home.core.cards.AnswerCard(
                                com.aether.home.core.cards.CardKind.DROP, "Aether Fast Drop", "Von ${item.from}",
                                listOf(if (item.kind == com.aether.home.core.sync.DropKind.FILE) item.fileName.substringAfter('_') else item.text.take(300)),
                                actions = listOf("Öffnen" to "@drop:${item.id}"),
                                durationMs = 60_000,
                            ),
                        )
                    }
                }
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
                    is ConnectorEvent.InstalledMany -> if (proactivity != Proactivity.RESERVED) append(
                        ChatMessage.Role.NOTICE,
                        if (e.names.size == 1) "„${e.names[0]}“ ist installiert und einsatzbereit."
                        else "${e.names.size} Konnektoren installiert: ${e.names.joinToString(", ")}.",
                    )
                    is ConnectorEvent.Failed -> append(ChatMessage.Role.NOTICE, "„${e.name}“: ${e.reason}")
                }
            }
        }
    }

    private fun cleanExample(u: String) = u.replace(Regex("[\\[\\]()]"), "").replace(Regex("\\|[^ ]*"), "").replace(Regex("\\{(\\w+)\\}"), "…")

    fun submit(text: String, fromVoice: Boolean = false) {
        if (c.updater.interactionBlocked) return
        val clean = text.trim().take(MAX_INPUT)
        if (clean.isEmpty()) return

        val verdict = c.moderation.checkUserInput(clean)
        if (verdict is ModerationVerdict.Blocked) {
            // Der beanstandete Text wird bewusst NICHT angezeigt oder weitergegeben.
            append(ChatMessage.Role.NOTICE, verdict.userMessage)
            return
        }
        val wake = c.wakeWord.profile.value.wakeWord
        val stripped = clean.replaceFirst(Regex("^" + Regex.escape(wake) + """[ ,:]+""", RegexOption.IGNORE_CASE), "")
        val memory = com.aether.home.core.tools.MiniMemory.parse(stripped)
        val localMemory = when (memory) {
            null -> false
            is com.aether.home.core.tools.MemoryCommand.Recall -> !memory.strict || (!c.guestMode && c.memory.find(memory.query) != null)
            else -> true
        }
        append(ChatMessage.Role.USER, clean, includeInAiHistory = !localMemory)
        c.voice.stop()
        c.llm.cancel(); c.cloud.cancel()

        job?.cancel()
        job = viewModelScope.launch {
            _status.value = AssistantStatus.THINKING
            var ended = false
            try {
                ended = process(clean, fromVoice)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reply("Entschuldige, dabei ist ein Fehler aufgetreten.")
            } finally {
                if (_status.value == AssistantStatus.THINKING) _status.value = AssistantStatus.IDLE
            }
            if (fromVoice && !ended) continueConversation()
        }
    }

    /** Verarbeitet eine Eingabe. Gibt true zurück, wenn das Gespräch damit beendet wurde. */
    private suspend fun process(clean: String, fromVoice: Boolean, allowSplit: Boolean = true): Boolean {
        val settings = c.settings.current()
        val wake = c.wakeWord.profile.value.wakeWord
        val intro = clean.trimEnd('.', '!', '?').let { text ->
            if (text.startsWith(wake, ignoreCase = true)) text.drop(wake.length).trimStart(' ', ',') else text
        }
        val name = introduction.matchEntire(intro)?.groupValues?.get(1)
        if (name != null && name.length <= 48 &&
            (fromVoice || intro.startsWith("ich hei", ignoreCase = true)) &&
            name.substringBefore(' ').lowercase() !in setOf("müde", "krank", "hungrig", "durstig", "traurig", "fertig", "wach", "da", "hier", "bereit", "wieder", "zu", "ein", "eine", "nicht", "glücklich", "sauer")
        ) {
            if (settings.privacyMode || c.guestMode) reply("In diesem Modus ist die Gesichtsspeicherung gesperrt.")
            else {
                _faceEnrollment.value = name
                reply("Okay, ich merke mir dein Gesicht für $name, wenn du den Scan bestätigst.")
            }
            return true
        }
        val response = com.aether.home.core.tools.DeviceVoiceCommands.normalize(clean, wake)
        val offer = c.updater.downloadOffer.value
        if (offer != null && offer == announcedUpdateVersion && _pending.value == null &&
            awaiting == null && awaitingSkill == null && !awaitingRadio && !c.householdAssistant.isAwaiting
        ) {
            val accepted = response in confirmWords || response in setOf("runterladen", "herunterladen", "ja herunterladen", "ja runterladen")
            val declined = cancelWords.any { it == response }
            if ((accepted || declined) && c.updater.answerDownloadOffer(offer, accepted)) {
                announcedUpdateVersion = null
                reply(if (accepted) "Ich lade das Update herunter." else "Okay, ich lade es nicht herunter.")
                return true
            }
        }
        val isAnswer = (confirmWords + cancelWords).any { clean.equals(it, ignoreCase = true) }
        if (allowSplit && !isAnswer) queuedParts = emptyList()
        // Mehrere Befehle in einem Satz – nur wenn jeder Teil lokal sicher erkannt wird.
        if (allowSplit && !isAnswer && _pending.value == null && awaiting == null && awaitingSkill == null &&
            !awaitingRadio && !c.householdAssistant.isAwaiting
        ) {
            com.aether.home.core.tools.MultiCommand.split(clean, c.wakeWord.profile.value.wakeWord) { part ->
                part.trim().contains(' ') && (c.connectors.match(part)?.confidence ?: 0.0) >= SPLIT_CONFIDENCE
            }?.let { parts ->
                runParts(parts, fromVoice)
                return false
            }
        }
        // Kontext: „und morgen?“ -> vollständige Frage (nur kurz nach der vorherigen Anfrage).
        val now = System.currentTimeMillis()
        val resolved = if (settings.useContext && now - lastInputAt < CONTEXT_MS) FollowUpResolver.resolve(clean, lastUserResolved) else clean
        lastInputAt = now
        lastUserResolved = resolved

        val wakeWord = c.wakeWord.profile.value.wakeWord
        val command = DeviceVoiceCommands.normalize(clean, wakeWord)
        val volume = com.aether.home.core.media.MediaVolumeCommand.parseRequest(clean, wakeWord)
        if (volume != null) {
            val changed = c.media.volume(volume.command.direction, volume.steps)
            reply(if (changed) volume.command.feedback else "Die Medienlautstärke lässt sich gerade nicht ändern.", speak = false)
            return false
        }
        c.skills.recentSong()?.takeIf { DeviceVoiceCommands.playsRecognizedSong(command) }?.let { song ->
            val spotifyCommand = com.aether.home.core.media.SongId.spotifyCommand(song)
            if (!handleConnectorCommand(spotifyCommand)) reply("Dafür brauche ich den Skill „Spotify & Webradio“.")
            return false
        }
        if (DeviceVoiceCommands.turnsDisplayOff(command)) {
            if (!c.nightDisplay.canTurnOff()) {
                reply("Dafür braucht Aether den Geräte-Administrator. Den kannst du unter Einstellungen → Berechtigungen freigeben.")
            } else {
                reply("Gute Nacht, Display aus.")
                kotlinx.coroutines.delay(1_500)
                c.nightDisplay.turnOffNow()
            }
            return false
        }
        DeviceVoiceCommands.brightnessDelta(command)?.let { delta ->
            val changed = c.systemAccess.adjustBrightness(delta)
            reply(
                if (!changed) "Erlaube Aether in den Android-Einstellungen, Systemeinstellungen zu ändern."
                else if (delta > 0) "Der Bildschirm ist heller." else "Der Bildschirm ist dunkler.",
            )
            return false
        }
        if (DeviceVoiceCommands.installsUpdate(command) || DeviceVoiceCommands.checksAndInstallsUpdate(command)) {
            val both = DeviceVoiceCommands.checksAndInstallsUpdate(command)
            reply(c.appScope.async { c.updater.installFromVoice(checkFirst = both) }.await())
            return false
        }
        if (com.aether.home.core.media.NowPlayingQuestion.asksToRecognize(clean, wakeWord)) {
            recognizeSong()
            return false
        }
        if (DeviceVoiceCommands.checksForUpdates(command)) {
            val result = c.appScope.async { c.updater.check() }.await()
            reply(when (result) {
                is UpdateState.Available -> "Aether ${result.manifest.versionName} ist verfügbar. Du kannst es unter App-Updates herunterladen."
                is UpdateState.UpToDate, UpdateState.Finished -> "Aether ist auf dem neuesten Stand."
                is UpdateState.ReadyToInstall, is UpdateState.NeedsInstallPermission -> "Das Update wurde schon geladen. Öffne App-Updates, um es zu installieren."
                is UpdateState.Error -> result.message
                else -> "Eine Update-Prüfung läuft bereits."
            })
            return false
        }
        if (DeviceVoiceCommands.takesHatPhoto(command)) {
            val camera = c.connectors.get("aether.camera")
            val result = when {
                settings.privacyMode || c.guestMode -> "In diesem Modus ist die Kamera gesperrt."
                camera?.state?.enabled == false -> "Aktiviere zuerst den Kamera-Skill."
                camera?.setting("save_photos") == "false" -> "Das Speichern von Fotos ist in den Kamera-Einstellungen ausgeschaltet."
                !c.presence.hasCameraPermission() -> {
                    _permission.value = PermissionRequest(Manifest.permission.CAMERA, "Für das Foto brauche ich die Kamera.", null)
                    "Erlaube den Kamerazugriff und wiederhole danach den Fotobefehl."
                }
                else -> c.builtins.takePhotoWithHat(front = camera?.setting("camera") != "back")
            }
            reply(result)
            return false
        }
        if (com.aether.home.core.media.NowPlayingQuestion.matches(clean, c.wakeWord.profile.value.wakeWord)) {
            // Erst den Titel vom Gerät/Radio, nur ohne Treffer kurz übers Mikrofon (wenn der Skill eingerichtet ist).
            val track = currentTrack()
            if (track == NO_TRACK && c.skills.songIdReady()) recognizeSong() else reply(track)
            return false
        }
        com.aether.home.core.tools.TableGames.reply(clean)?.let {
            reply(it)
            return false
        }
        if (handleAwaiting(clean)) return false
        awaitingSkill?.let { (id, original) ->
            awaitingSkill = null
            when {
                confirmWords.any { clean.equals(it, ignoreCase = true) } || Regex("^(ja|jo|klar|gerne?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(clean) -> { activateSkill(id, original); return false }
                cancelWords.any { clean.equals(it, ignoreCase = true) } || Regex("^(nein|nee|lieber nicht)\\b", RegexOption.IGNORE_CASE).containsMatchIn(clean) -> { reply("Okay, dann nicht."); return false }
                else -> Unit // neue Anfrage – normal weiter
            }
        }
        if (awaitingRadio) {
            awaitingRadio = false
            if (cancelWords.none { clean.equals(it, ignoreCase = true) }) { handleRadio(RadioCommand.Play(clean)); return false }
        }
        if (fromVoice && inConversation && _pending.value == null && ConversationEnd.isEnd(clean)) {
            inConversation = false
            reply(if (clean.lowercase().contains("danke")) "Gern geschehen!" else "Okay.")
            return true
        }
        com.aether.home.core.routines.SystemCommands.parse(resolved)?.let { step ->
            if (_pending.value == null && awaiting == null) { reply(runSystemStep(step, deferred = null) ?: "Erledigt."); return false }
        }
        c.routines.match(resolved)?.let { r -> runRoutine(r); return true }
        com.aether.home.core.sync.LinkParser.parse(resolved)?.let { cmd -> handleLink(cmd); return false }
        c.householdAssistant.handle(resolved)?.let { r -> replyHousehold(r); return false }
        RadioParser.parse(resolved)?.let { cmd -> handleRadio(cmd); return false }
        com.aether.home.core.tools.GuestMode.parse(resolved)?.let { on -> setGuestMode(on); return false }
        com.aether.home.core.tools.Focus.parse(resolved)?.let { cmd -> handleFocus(cmd); return false }
        if (com.aether.home.core.tools.WifiQr.isShowCommand(resolved)) { showGuestWifi(); return false }
        com.aether.home.core.tools.MiniMemory.parse(resolved)?.let { cmd ->
            if (cmd !is com.aether.home.core.tools.MemoryCommand.Recall || !cmd.strict) { handleMemory(cmd); return false }
        }
        // Fast-Path „Stopp“: sofort Ruhe (Sprachausgabe + Radio), ohne KI.
        if (FastPath.isStop(clean) && _pending.value == null && awaiting == null) {
            c.voice.stop()
            c.llm.cancel(); c.cloud.cancel()
            if (c.radio.ui.value.playing) c.radio.stop()
            inConversation = false
            append(ChatMessage.Role.NOTICE, "Gestoppt.")
            _status.value = AssistantStatus.IDLE
            return true
        }
        if (cancelWords.any { clean.equals(it, ignoreCase = true) } && _pending.value != null) {
            cancelPending(); return false
        }
        if (confirmWords.any { clean.equals(it, ignoreCase = true) } && _pending.value != null) {
            confirmPending(); return false
        }
        val spotifyCommand = DeviceVoiceCommands.normalize(clean.trimEnd('.', '!', '?'), wakeWord)
        if (DeviceVoiceCommands.connectsSpotify(spotifyCommand)) {
            reply(
                when {
                    c.guestMode -> "Im Gastprofil kann ich kein Spotify-Konto verbinden."
                    !c.privateSpotify.enabled -> com.aether.home.connectors.PrivateSpotify.SETUP_HINT
                    else -> c.privateSpotify.beginConnection()
                },
            )
            return false
        }
        if (DeviceVoiceCommands.disconnectsSpotify(spotifyCommand)) {
            reply(if (c.privateSpotify.enabled) c.privateSpotify.disconnect() else "Es ist kein Spotify-Konto verbunden.")
            return false
        }
        if (handleConnectorCommand(resolved)) return false
        if (offerSkill(resolved)) return false
        // „Wie lautet X?“ – nur beantworten, wenn wirklich etwas gemerkt ist; sonst normal weiter (KI).
        (com.aether.home.core.tools.MiniMemory.parse(resolved) as? com.aether.home.core.tools.MemoryCommand.Recall)?.let { q ->
            if (!c.guestMode && c.memory.find(q.query) != null) {
                handleMemory(q)
                return false
            }
        }
        val aiActive = c.ai.available()
        c.brain.known(resolved, aiAvailable = aiActive)?.let { reply(it); return false }
        if (aiActive && answerWithAi(clean, resolved)) return false
        reply(c.ai.unavailableReason() ?: c.brain.reply(resolved, _messages.value))
        return false
    }

    /** Führt Teilbefehle der Reihe nach aus; wartet ein Teil auf „Ja“/eine Angabe, kommt der Rest danach. */
    private suspend fun runParts(parts: List<String>, fromVoice: Boolean) {
        for ((i, part) in parts.withIndex()) {
            append(ChatMessage.Role.NOTICE, "Befehl ${i + 1} von ${parts.size}: „$part“")
            process(part, fromVoice, allowSplit = false)
            if (_pending.value != null || awaiting != null || c.householdAssistant.isAwaiting) {
                queuedParts = parts.drop(i + 1)
                return
            }
        }
    }

    private suspend fun runQueuedParts() {
        val rest = queuedParts
        queuedParts = emptyList()
        if (rest.isNotEmpty()) runParts(rest, fromVoice = false)
    }

    /** Antwort des lokalen Sprachmodells – Satz für Satz vorgelesen, während es noch schreibt. */
    private suspend fun answerWithAi(original: String, resolved: String): Boolean {
        val history = _messages.value
            .filter { it.role == ChatMessage.Role.USER || it.role == ChatMessage.Role.AETHER }
            .dropLast(1) // die aktuelle Eingabe
            .filter { it.includeInAiHistory && it.text != THINKING_TEXT }
            .takeLast(16)
            .map { com.aether.home.core.ai.Turn(it.role == ChatMessage.Role.USER, it.text) }
        // Kontext-Auflösung nur weitergeben, wenn sie etwas ergänzt hat – sonst die Originalfrage (natürlicher für das Modell).
        val input = if (resolved != original && !resolved.contains(" – ")) resolved else original
        val msgId = nextId++
        _messages.update { (it + ChatMessage(msgId, ChatMessage.Role.AETHER, THINKING_TEXT)).takeLast(MAX_HISTORY) }
        val speakOn = c.settings.current().speakReplies
        var blocked = false
        val answer = try {
            c.ai.answer(
                input, history,
                onText = { t -> if (!blocked && t.isNotBlank()) setMessageText(msgId, t) },
                onSentence = { sentence ->
                    if (c.moderation.checkAssistantOutput(sentence) is ModerationVerdict.Blocked) {
                        blocked = true
                        c.voice.stop()
                    } else if (!blocked && speakOn) {
                        _status.value = AssistantStatus.SPEAKING
                        c.voice.enqueue(sentence)
                    }
                },
            )
        } catch (e: CancellationException) {
            removeMessage(msgId)
            throw e
        } catch (e: com.aether.home.ai.CloudException) {
            removeMessage(msgId)
            val provider = c.settings.current().cloudProvider.label
            val reason = com.aether.home.core.cloud.CloudErrors.describe(e.failure)
            reply("Cloud-KI ($provider) konnte nicht antworten: $reason.")
            return true
        } catch (e: Exception) {
            removeMessage(msgId)
            reply("Das KI-Modell konnte nicht antworten. Prüfe Einstellungen → KI.")
            return true
        }
        if (answer == null) { removeMessage(msgId); return false }
        if (answer.fallbackReason != lastFallbackNotice) {
            val reason = answer.fallbackReason
            if (reason != null) append(ChatMessage.Role.NOTICE, "Lokale KI: $reason")
            else if (lastFallbackNotice != null && answer.cloud) append(ChatMessage.Role.NOTICE, "Wieder mit Cloud-KI verbunden.")
            lastFallbackNotice = answer.fallbackReason
        }

        val command = answer.command
        if (command != null) {
            removeMessage(msgId)
            append(ChatMessage.Role.NOTICE, "Verstanden als: „$command“")
            c.householdAssistant.handle(command)?.let { replyHousehold(it); return true }
            if (handleConnectorCommand(command) || offerSkill(command)) return true
            reply(answer.speech.ifBlank { "Das kann ich leider noch nicht." })
            return true
        }
        val finalText = answer.speech.ifBlank { "Darauf habe ich gerade keine Antwort." }
        if (blocked || c.moderation.checkAssistantOutput(finalText) is ModerationVerdict.Blocked) {
            c.voice.stop()
            setMessageText(msgId, "Diese Antwort wurde vom Inhaltsfilter zurückgehalten.")
        } else {
            setMessageText(msgId, finalText)
            if (!answer.streamed && speakOn) speak(finalText)
        }
        lastReply = finalText
        if (_status.value == AssistantStatus.THINKING) _status.value = if (c.voice.speaking.value) AssistantStatus.SPEAKING else AssistantStatus.IDLE
        return true
    }

    /** Über das Teilen-Menü empfangenes Bild analysieren (Cloud-Vision, offline ML Kit). */
    private suspend fun handleSharedImage(question: String) {
        c.idle.onUserActivity()
        val bmp = c.builtins.latestImage?.invoke() ?: return
        append(ChatMessage.Role.USER, question.ifBlank { "Geteiltes Bild: Was ist darauf?" })
        _status.value = AssistantStatus.THINKING
        try {
            val parsed = com.aether.home.core.vision.VisionRequests.parse(question.ifBlank { "Analysiere das Bild" })
            val req = parsed.copy(source = com.aether.home.core.vision.VisionSource.LATEST, question = question)
            val allowCloud = c.connectors.installed.value.firstOrNull { it.id == "aether.camera" }?.setting("vision_cloud") != "false"
            val r = c.vision.analyze(bmp, req, brief = c.settings.current().detailLevel == com.aether.home.core.settings.DetailLevel.BRIEF, allowCloud = allowCloud)
            c.proactive.showCard(com.aether.home.media.VisionService.card(r, req.mode))
            if (r.streamed) {
                append(ChatMessage.Role.AETHER, r.text)
                lastReply = r.text
                if (_status.value == AssistantStatus.THINKING) _status.value = AssistantStatus.IDLE
            } else {
                reply(r.text)
            }
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun handleRadio(cmd: RadioCommand) {
        when (cmd) {
            is RadioCommand.Play -> {
                val q = cmd.query
                if (q == null) {
                    if (c.radio.resume()) reply("Radio läuft: ${c.radio.ui.value.station?.name ?: ""}".trimEnd(' ', ':'))
                    else { awaitingRadio = true; reply("Welchen Sender möchtest du hören?") }
                    return
                }
                if (!c.connectivity.currentlyOnline()) { reply("Fürs Radio brauche ich eine Internetverbindung."); return }
                val station = c.radio.playByName(q)
                if (station == null) reply("Ich habe keinen Sender „$q“ gefunden. In der Radio-Ansicht kannst du suchen.")
                else reply("Hier ist ${station.name}.")
            }
            RadioCommand.Stop -> { c.radio.stop(); reply("Radio ist aus.") }
            RadioCommand.WhatsPlaying -> {
                val r = c.radio.ui.value
                val other = c.nowPlaying.state.value
                reply(
                    when {
                        r.playing && r.streamTitle != null -> "Auf ${r.station?.name}: ${r.streamTitle}."
                        r.playing -> "Gerade läuft ${r.station?.name}. Der Sender verrät leider keinen Titel."
                        other != null && other.playing -> "${other.title}${other.artist?.let { " von $it" } ?: ""} – in ${other.app}."
                        !c.nowPlaying.hasAccess() -> "Gerade läuft kein Radio. Für Musik aus anderen Apps braucht Aether den Zugriff „Läuft gerade“ (Einstellungen → Dashboard-Modus)."
                        else -> "Gerade läuft nichts."
                    },
                )
            }
            RadioCommand.Favorite -> {
                val st = c.radio.ui.value.station
                if (st == null) reply("Es läuft gerade kein Sender.")
                else reply(if (c.radio.toggleFavorite(st)) "${st.name} ist jetzt ein Favorit." else "${st.name} ist kein Favorit mehr.")
            }
        }
    }

    private fun setMessageText(id: Long, text: String) =
        _messages.update { list -> list.map { if (it.id == id) it.copy(text = text) else it } }

    private fun removeMessage(id: Long) = _messages.update { list -> list.filterNot { it.id == id } }

    /**
     * Live-Gespräch: Nach der Antwort automatisch weiter zuhören – im Konversations-Modus immer,
     * sonst nur, wenn Aether eine Rückfrage gestellt hat („Soll ich das ausführen?“).
     */
    private suspend fun continueConversation() {
        val s = c.settings.current()
        val asked = _pending.value != null || awaiting != null || c.householdAssistant.isAwaiting || lastReply.trimEnd().endsWith("?")
        if (!s.conversationMode && !asked) { inConversation = false; return }
        if (++conversationTurns > MAX_CONVERSATION_TURNS) { inConversation = false; conversationTurns = 0; return }
        withTimeoutOrNull(90_000) { c.voice.speaking.first { !it } }
        delay(300) // Nachhall der eigenen Stimme abwarten
        inConversation = true
        startVoiceInput(followUp = true)
    }

    private suspend fun replyHousehold(r: HouseholdAssistant.Reply) {
        _messages.update { (it + ChatMessage(nextId++, ChatMessage.Role.AETHER, r.text, r.lines)).takeLast(MAX_HISTORY) }
        r.card?.let { kind -> c.proactive.showCard(householdCard(kind, r)) }
        lastReply = r.text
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
    private suspend fun offerSkill(text: String): Boolean {
        // Fehlender/ausgeschalteter Skill? Gezielt anbieten statt die KI raten zu lassen.
        c.connectors.suggestSkill(text)?.let { sug ->
            awaitingSkill = sug.connectorId to text
            val q = if (sug.installed) "Dafür brauche ich den Skill „${sug.name}“ – soll ich ihn aktivieren?"
            else "Dafür brauche ich den Skill „${sug.name}“ – soll ich ihn herunterladen und aktivieren?"
            append(ChatMessage.Role.AETHER, q, ChatAction(if (sug.installed) "Aktivieren" else "Herunterladen & aktivieren", ChatAction.Kind.ACTIVATE_SKILL, sug.connectorId))
            lastReply = q
            _status.value = AssistantStatus.IDLE
            speak(q)
            return true
        }
        return false
    }

    private suspend fun handleConnectorCommand(text: String): Boolean {
        val match = c.connectors.match(text) ?: return false
        if (match.confidence < MIN_CONFIDENCE) return false
        val connector = c.connectors.get(match.connectorId) ?: return false
        val action = connector.manifest.action(match.actionId) ?: return false
        if (c.guestMode && connector.id in com.aether.home.core.tools.GuestMode.privateConnectors) {
            reply("Im Gastprofil ist „${connector.manifest.name}“ gesperrt. Sag „Gastmodus aus“ und entsperre mit deiner Displaysperre.")
            return true
        }
        val p = PendingAction(
            connector.id, action.id, connector.manifest.name, action.title, action.icon ?: connector.manifest.icon, action.risk,
            match.params + ("_input" to text), describe(action.title, match.params),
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
        job = viewModelScope.launch { run(p); runQueuedParts() }
    }

    fun cancelPending() {
        if (_pending.value == null) return
        _pending.value = null
        viewModelScope.launch { reply("Okay, abgebrochen."); runQueuedParts() }
    }

    private suspend fun run(p: PendingAction) {
        if (c.guestMode && p.connectorId in com.aether.home.core.tools.GuestMode.privateConnectors) {
            reply("Im Gastprofil ist das gesperrt.")
            return
        }
        _status.value = AssistantStatus.THINKING
        val detail = c.settings.current().detailLevel
        when (val r = c.executor.execute(p.connectorId, p.actionId, p.params, detail)) {
            is ActionResult.Done -> {
                _messages.update { (it + ChatMessage(nextId++, ChatMessage.Role.AETHER, r.message, r.lines, r.images)).takeLast(MAX_HISTORY) }
                (r.card ?: autoCard(p, r))?.let { c.proactive.showCard(it) }
                if (!r.spoken) speak(r.message + if (r.lines.isNotEmpty() && detail.ordinal >= 1) " " + r.lines.take(4).joinToString(". ") else "")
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

    private fun currentTrack(): String {
        c.nowPlaying.refresh()
        val media = c.nowPlaying.state.value
        if (media?.playing == true && media.packageName != com.aether.home.BuildConfig.APPLICATION_ID) {
            val artist = media.artist?.takeIf { it.isNotBlank() }?.let { " von $it" }.orEmpty()
            return "Gerade läuft „${media.title}“$artist auf ${media.app}."
        }
        val radio = c.radio.ui.value
        if (radio.playing) {
            val station = radio.station?.name ?: "Radio"
            val song = radio.streamTitle?.takeIf { it.isNotBlank() }
            return if (song != null) "Auf $station läuft „$song“."
                else "$station läuft. Der Sender meldet gerade keinen Liedtitel."
        }
        if (!c.nowPlaying.hasAccess() && c.media.isMusicActive()) {
            return "Für den Liedtitel brauche ich den Zugriff „Läuft gerade“. Den kannst du in den Android-Einstellungen freigeben."
        }
        return NO_TRACK
    }

    /** Musikerkennung: kurz ansagen, dann etwa 8 s zuhören (Sprachausgabe ist dabei still). */
    private suspend fun recognizeSong() {
        if (c.skills.songIdReady()) {
            append(ChatMessage.Role.NOTICE, "Ich höre kurz zu …")
            c.voice.stop()
        }
        _status.value = AssistantStatus.LISTENING
        reply(c.appScope.async { c.skills.recognize() }.await())
    }

    private suspend fun reply(text: String, speak: Boolean = true, includeInAiHistory: Boolean = true) {
        val safe = when (c.moderation.checkAssistantOutput(text)) {
            is ModerationVerdict.Blocked -> "Diese Antwort wurde vom Inhaltsfilter zurückgehalten."
            ModerationVerdict.Allowed -> text
        }
        append(ChatMessage.Role.AETHER, safe, includeInAiHistory = includeInAiHistory)
        lastReply = safe
        _status.value = AssistantStatus.IDLE
        if (speak) speak(safe)
    }

    private suspend fun speak(text: String) {
        if (c.settings.current().speakReplies) c.voice.say(text)
    }

    fun startVoiceInput(followUp: Boolean = false) {
        if (c.updater.interactionBlocked) return
        if (!followUp) { inConversation = false; conversationTurns = 0 }
        job?.cancel()
        c.voice.stop()
        c.llm.cancel(); c.cloud.cancel()
        // Modell schon laden, während der Nutzer spricht – spart Sekunden bei der ersten Antwort.
        viewModelScope.launch { runCatching { c.ai.preload() } }
        job = viewModelScope.launch {
            _status.value = AssistantStatus.LISTENING
            c.idle.hold(HOLD)
            try {
                when (val r = c.wakeWord.captureUtterance()) {
                    is CaptureResult.Heard -> {
                        _status.value = AssistantStatus.IDLE
                        submit(r.alternatives.first(), fromVoice = true)
                    }
                    // Im Live-Gespräch endet Stille das Gespräch leise – keine Fehlermeldung.
                    else -> if (followUp) inConversation = false else append(ChatMessage.Role.NOTICE, r.describe())
                }
            } finally {
                c.idle.release(HOLD)
                if (_status.value == AssistantStatus.LISTENING) _status.value = AssistantStatus.IDLE
            }
        }
    }

    /** Beendet ein laufendes Live-Gespräch (z. B. Tippen auf „Stopp“). */
    fun endConversation() {
        inConversation = false
        conversationTurns = 0
        job?.cancel()
        c.voice.stop()
        c.llm.cancel(); c.cloud.cancel()
        _status.value = AssistantStatus.IDLE
    }

    fun stopSpeaking() = c.voice.stop()

    /** Barge-In: Tippen während Aether spricht/nachdenkt → sofort still und wieder zuhören. */
    fun bargeIn() {
        if (c.updater.interactionBlocked) return
        val st = _status.value
        if (st != AssistantStatus.SPEAKING && st != AssistantStatus.THINKING) return
        inConversation = true
        startVoiceInput(followUp = true)
    }

    /** Skill installieren/aktivieren (Knopf oder „ja“) und die ursprüngliche Anfrage gleich ausführen. */
    fun activateSkill(id: String, original: String? = null) {
        val request = original ?: awaitingSkill?.takeIf { it.first == id }?.second
        awaitingSkill = null
        viewModelScope.launch {
            _status.value = AssistantStatus.THINKING
            val err = c.connectors.activate(id)
            val name = c.connectors.get(id)?.manifest?.name ?: id
            if (err != null) {
                _status.value = AssistantStatus.IDLE
                reply("„$name“ konnte nicht aktiviert werden: $err")
                return@launch
            }
            append(ChatMessage.Role.NOTICE, "„$name“ ist aktiv – sofort nutzbar.")
            _status.value = AssistantStatus.IDLE
            if (request != null) submit(request) else reply("Fertig, „$name“ ist aktiviert.")
        }
    }

    // ───────────── Karten ─────────────

    private fun autoCard(p: PendingAction, r: ActionResult.Done): com.aether.home.core.cards.AnswerCard? {
        val builtin = c.connectors.get(p.connectorId)?.manifest?.action(p.actionId)?.handler?.builtin
        val kind = com.aether.home.core.cards.Cards.kindForBuiltin(builtin) ?: return null
        return com.aether.home.core.cards.AnswerCard.of(kind, p.connectorName, r.message, r.lines)
    }

    private fun householdCard(kind: com.aether.home.core.cards.CardKind, r: HouseholdAssistant.Reply): com.aether.home.core.cards.AnswerCard {
        val st = c.household.state.value
        return when (kind) {
            com.aether.home.core.cards.CardKind.LIST -> {
                val open = st.shopping.filter { !it.done }
                com.aether.home.core.cards.AnswerCard.of(kind, "Einkaufsliste", r.text, open.map { "☐ ${it.text}" }, listOf("An Handy senden" to "Schick die Einkaufsliste ans Handy"))
            }
            com.aether.home.core.cards.CardKind.TIMER -> {
                val now = System.currentTimeMillis()
                val timers = st.timers.map { t -> "⏱ ${t.label ?: "Timer"}: ${com.aether.home.core.household.Durations.clock((t.endsAtMs - now) / 1000)}" }
                com.aether.home.core.cards.AnswerCard.of(kind, "Timer & Wecker", r.text, timers + r.lines)
            }
            else -> com.aether.home.core.cards.AnswerCard.of(kind, "Aether", r.text, r.lines)
        }
    }

    /** Knopf auf einer Karte: Befehl ausführen oder Aether Fast Drop-Element öffnen. */
    fun onCardAction(command: String) {
        c.proactive.dismissCard()
        if (command.startsWith("@drop:")) { openDrop(command.removePrefix("@drop:")); return }
        submit(command)
    }

    fun openDrop(id: String) {
        val item = c.link.inbox.value.firstOrNull { it.id == id } ?: return
        val intent = when (item.kind) {
            com.aether.home.core.sync.DropKind.LINK -> android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(item.text))
            com.aether.home.core.sync.DropKind.FILE -> {
                val f = c.link.fileOf(item) ?: return
                val shared = c.fileShare.fromPrivateFile(f, item.mime)
                android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(shared.uri, shared.mime)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            else -> { append(ChatMessage.Role.AETHER, item.text); return }
        }.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { c.appContext.startActivity(intent) }.onFailure { append(ChatMessage.Role.NOTICE, "Keine App zum Öffnen gefunden.") }
    }

    // ───────────── 0.9: Mini-Memory, Fokus, Gäste-WLAN, Gastprofil ─────────────

    private suspend fun handleMemory(cmd: com.aether.home.core.tools.MemoryCommand) {
        lastUserResolved = null
        suspend fun say(text: String) = reply(text, includeInAiHistory = false)
        if (c.guestMode) { say("Im Gastprofil merke ich mir nichts und gebe nichts Gemerktes heraus."); return }
        val mm = com.aether.home.core.tools.MiniMemory
        when (cmd) {
            is com.aether.home.core.tools.MemoryCommand.Remember -> {
                if (mm.isSecret(cmd.label) || mm.isSecret(cmd.value)) {
                    say("Passwörter, PINs oder Kontonummern speichere ich aus Sicherheitsgründen nicht.")
                    return
                }
                val f = c.memory.remember(cmd.label, cmd.value)
                say(if (f == null) "Das kann ich mir leider nicht merken." else "Okay, gemerkt: ${if (f.label.isBlank() || f.label == f.value.take(f.label.length)) f.value else "${f.label}: ${f.value}"}.")
            }
            is com.aether.home.core.tools.MemoryCommand.Recall -> {
                val f = c.memory.find(cmd.query)
                say(if (f != null) mm.answer(f) else "Dazu habe ich mir nichts gemerkt.")
            }
            is com.aether.home.core.tools.MemoryCommand.Forget -> {
                val f = c.memory.forget(cmd.query)
                say(if (f != null) "Vergessen: ${f.label.ifBlank { f.value }}." else "Dazu habe ich mir nichts gemerkt.")
            }
            com.aether.home.core.tools.MemoryCommand.ListAll -> {
                val facts = c.memory.facts.value
                if (facts.isEmpty()) { say("Ich habe mir noch nichts gemerkt. Sag zum Beispiel: „Merk dir, der Müll kommt dienstags“."); return }
                val lines = facts.take(12).map { if (it.label.isBlank()) it.value else "${it.label}: ${it.value}" }
                c.proactive.showCard(com.aether.home.core.cards.AnswerCard.of(com.aether.home.core.cards.CardKind.INFO, "Gemerkt", "${facts.size} Einträge", lines))
                say("Ich habe mir ${facts.size} Dinge gemerkt – sie stehen auf dem Bildschirm.")
            }
        }
    }

    private suspend fun handleFocus(cmd: com.aether.home.core.tools.FocusCommand) {
        when (cmd) {
            is com.aether.home.core.tools.FocusCommand.Start -> {
                val dnd = c.focus.begin(cmd.minutes)
                reply("Fokus-Modus für ${cmd.minutes} Minuten." + if (dnd) " Nicht stören ist an." else " Für „Nicht stören“ fehlt die Freigabe (Einstellungen → System).")
            }
            com.aether.home.core.tools.FocusCommand.Stop -> reply(if (c.focus.stop()) "Fokus-Modus beendet." else "Es läuft gerade kein Fokus-Modus.")
            com.aether.home.core.tools.FocusCommand.Status -> {
                val ms = c.focus.remainingMs()
                reply(if (ms > 0) "Noch ${(ms + 59_999) / 60_000} Minuten Fokus." else "Es läuft gerade kein Fokus-Modus.")
            }
        }
    }

    /** Kachel „Fokus“: an ↔ aus. */
    fun toggleFocus() {
        viewModelScope.launch {
            if (c.focus.remainingMs() > 0) handleFocus(com.aether.home.core.tools.FocusCommand.Stop)
            else handleFocus(com.aether.home.core.tools.FocusCommand.Start(com.aether.home.core.tools.Focus.DEFAULT_MINUTES))
        }
    }

    fun showGuestWifi() {
        viewModelScope.launch {
            val s = c.settings.current()
            if (s.guestWifiSsid.isBlank()) reply("Trag zuerst dein Gäste-WLAN ein: Einstellungen → Dashboard-Modus → Werkzeuge.")
            else { _wifiQr.value = true; reply("Hier ist das Gäste-WLAN „${s.guestWifiSsid}“ – einfach mit der Handykamera scannen.") }
        }
    }

    fun dismissGuestWifi() { _wifiQr.value = false }

    /** Gastprofil an: sofort. Aus: nur nach der Displaysperre des Geräts. */
    fun setGuestMode(on: Boolean) {
        viewModelScope.launch {
            if (on) {
                c.settings.setGuestMode(true)
                reply("Gastprofil an: Nachrichten, Termine, Fotos, Fernsteuerung und Gemerktes sind gesperrt.")
            } else if (c.guestMode) {
                _unlockRequest.value = true
                reply("Bitte mit der Displaysperre bestätigen.", speak = false)
            } else reply("Das Gastprofil ist schon aus.")
        }
    }

    /** Ergebnis der Displaysperre: [ok] = bestätigt; [noLock] = Gerät hat keine Sperre eingerichtet. */
    fun onGuestUnlock(ok: Boolean, noLock: Boolean = false) {
        _unlockRequest.value = false
        viewModelScope.launch {
            if (ok || noLock) {
                c.settings.setGuestMode(false)
                append(ChatMessage.Role.NOTICE, if (noLock) "Gastprofil aus. Tipp: Richte eine Displaysperre ein, damit Gäste es nicht selbst beenden können." else "Privates Profil entsperrt.")
            } else append(ChatMessage.Role.NOTICE, "Nicht bestätigt – das Gastprofil bleibt an.")
        }
    }

    // ───────────── Privatsphäre & Systembefehle ─────────────

    fun setPrivacy(on: Boolean) {
        viewModelScope.launch {
            c.settings.setPrivacyMode(on)
            // Läuft gerade eine Aufnahme (Knopf während des Zuhörens), sofort abbrechen.
            if (on && _status.value == AssistantStatus.LISTENING) {
                job?.cancel()
                _status.value = AssistantStatus.IDLE
            }
            append(ChatMessage.Role.NOTICE, if (on) "Privatsphäre an: Mikrofon und Kamera sind aus." else "Privatsphäre aus: Aether hört wieder auf „Aether“.")
        }
    }

    /**
     * Systemschritt ausführen. [deferred] sammelt Schritte, die erst NACH der Sprachausgabe laufen sollen
     * (Sperren, Bildschirmschoner); null = sofort ausführen. Rückgabe: kurze Meldung oder null.
     */
    private suspend fun runSystemStep(step: com.aether.home.core.routines.SystemStep, deferred: MutableList<() -> Unit>?): String? {
        return when (step) {
            SystemStep.CLOSE_APPS -> if (c.launcher.temporaryApps.value.isNotEmpty()) { c.launcher.returnToDashboard(); "Apps geschlossen" } else null
            SystemStep.SCREENSAVER -> { val a = { c.presence.sleepNow() }; if (deferred != null) deferred += a else a(); "Nacht-Bildschirm" }
            SystemStep.LOCK -> {
                if (!c.systemAccess.isAdmin() && !com.aether.home.system.AetherAccessibilityService.isRunning) "Sperren braucht die Freigabe „Geräteadministrator“ (Einstellungen → Systemverwaltung)"
                else { val a = { c.systemAccess.lockScreen(); Unit }; if (deferred != null) deferred += a else a(); "Bildschirm gesperrt" }
            }
            SystemStep.DND_ON -> if (c.systemAccess.setDoNotDisturb(true)) "Nicht stören an" else if (deferred == null) "Für „Nicht stören“ brauche ich die Freigabe (Einstellungen → Systemverwaltung)." else null
            SystemStep.DND_OFF -> if (c.systemAccess.setDoNotDisturb(false)) "Nicht stören aus" else if (deferred == null) "Für „Nicht stören“ brauche ich die Freigabe (Einstellungen → Systemverwaltung)." else null
            SystemStep.ALARM_CHECK -> c.household.nextAlarm()?.let { (_, at) ->
                val day = when (at.toLocalDate()) {
                    java.time.LocalDate.now() -> "heute"
                    java.time.LocalDate.now().plusDays(1) -> "morgen"
                    else -> at.format(java.time.format.DateTimeFormatter.ofPattern("EEEE", java.util.Locale.GERMAN))
                }
                "Dein Wecker klingelt $day um ${at.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))} Uhr"
            } ?: "Es ist kein Wecker gestellt"
            SystemStep.BRIEFING -> { val (text, card) = c.proactive.composeBriefing(); c.proactive.showCard(card); text }
            SystemStep.PRIVACY_ON -> { setPrivacy(true); if (deferred == null) "Privatsphäre ist an – Mikrofon und Kamera sind aus. Zum Beenden den roten Knopf antippen." else "Privatsphäre an" }
            SystemStep.PRIVACY_OFF -> { setPrivacy(false); "Privatsphäre ist aus." }
            SystemStep.RADIO_OFF -> if (c.radio.ui.value.playing) { c.radio.stop(); "Radio aus" } else null
        }
    }

    // ───────────── Routinen ─────────────

    private suspend fun runRoutine(r: com.aether.home.core.routines.Routine) {
        inConversation = false
        _status.value = AssistantStatus.THINKING
        val lines = mutableListOf<String>()
        val spoken = mutableListOf<String>()
        val deferred = mutableListOf<() -> Unit>()
        for (step in r.steps) {
            if (step.type == com.aether.home.core.routines.RoutineStep.SYSTEM) {
                val sys = com.aether.home.core.routines.SystemStep.of(step.value) ?: continue
                val msg = runSystemStep(sys, deferred) ?: continue
                lines += "✓ $msg"
                if (sys == com.aether.home.core.routines.SystemStep.ALARM_CHECK || sys == com.aether.home.core.routines.SystemStep.BRIEFING) spoken += msg
            } else {
                lines += runStepCommand(step.value)
            }
        }
        val final = r.reply.ifBlank { if (spoken.isEmpty()) "Routine „${r.name}“ erledigt." else "" }
        val speech = (spoken + final).filter { it.isNotBlank() }.joinToString(". ") { it.trimEnd('.') } + "."
        _messages.update { (it + ChatMessage(nextId++, ChatMessage.Role.AETHER, speech, lines)).takeLast(MAX_HISTORY) }
        lastReply = speech
        if (r.steps.none { it.value == com.aether.home.core.routines.SystemStep.BRIEFING.id }) {
            c.proactive.showCard(com.aether.home.core.cards.AnswerCard.of(com.aether.home.core.cards.CardKind.ROUTINE, r.name, "Routine", lines))
        }
        _status.value = AssistantStatus.IDLE
        speak(speech)
        if (deferred.isNotEmpty()) {
            withTimeoutOrNull(20_000) { c.voice.speaking.first { !it } }
            deferred.forEach { runCatching { it() } }
        }
    }

    /** Ein Routinen-Schritt als Befehl – ohne Rückfrage (die Routine wurde bewusst gestartet), aber nie Nachrichten. */
    private suspend fun runStepCommand(text: String): String {
        c.householdAssistant.handle(text)?.let { return "✓ ${it.text}" }
        val m = c.connectors.match(text)?.takeIf { it.confidence >= MIN_CONFIDENCE } ?: return "– $text: kein passender Skill aktiv"
        val conn = c.connectors.get(m.connectorId) ?: return "– $text: Skill fehlt"
        val action = conn.manifest.action(m.actionId) ?: return "– $text"
        if (action.risk == ActionRisk.HIGH) return "– $text: Nachrichten nur mit Bestätigung"
        return when (val r = c.executor.execute(conn.id, action.id, m.params, com.aether.home.core.settings.DetailLevel.BRIEF)) {
            is ActionResult.Done -> "✓ ${r.message}"
            is ActionResult.Failed -> "✗ $text: ${r.message}"
            is ActionResult.NeedsSetup -> "✗ $text: ${conn.manifest.name} einrichten"
            is ActionResult.NeedsInput -> "✗ $text: Angaben fehlen"
            is ActionResult.NeedsPermission -> "✗ $text: Berechtigung fehlt"
        }
    }

    /** Befehl im Hintergrund (Akku-Schutz-Steckdose) – nur Hinweis im Verlauf. */
    private fun runSilently(text: String) {
        viewModelScope.launch {
            val line = runStepCommand(text)
            append(ChatMessage.Role.NOTICE, "Akku-Schutz: $line")
        }
    }

    // ───────────── Intercom & Aether Fast Drop ─────────────

    private suspend fun handleLink(cmd: com.aether.home.core.sync.LinkCommand) {
        when (cmd) {
            is com.aether.home.core.sync.LinkCommand.Announce -> reply(c.link.announce(cmd.text))
            com.aether.home.core.sync.LinkCommand.SendClipboard -> {
                val clip = runCatching {
                    c.appContext.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(c.appContext)?.toString()
                }.getOrNull()
                if (clip.isNullOrBlank()) reply("Die Zwischenablage ist leer.") else reply(c.link.sendText(clip))
            }
            com.aether.home.core.sync.LinkCommand.ShowInbox -> {
                val items = c.link.inbox.value
                if (items.isEmpty()) { reply("Es ist nichts angekommen."); return }
                val lines = items.take(6).map { com.aether.home.core.sync.DropLogic.describe(it) }
                _messages.update { (it + ChatMessage(nextId++, ChatMessage.Role.AETHER, "Zuletzt empfangen:", lines)).takeLast(MAX_HISTORY) }
                c.proactive.showCard(com.aether.home.core.cards.AnswerCard.of(com.aether.home.core.cards.CardKind.DROP, "Aether Fast Drop", "${items.size} empfangen", lines, listOf("Neuestes öffnen" to "@drop:${items.first().id}")))
                speak("${items.size} Elemente empfangen. Das neueste: ${com.aether.home.core.sync.DropLogic.describe(items.first())}")
            }
        }
    }

    private fun append(role: ChatMessage.Role, text: String, action: ChatAction? = null, includeInAiHistory: Boolean = true) {
        // Verlauf begrenzen: konstanter Speicherbedarf, auch bei langem Betrieb als Wand-Display.
        _messages.update { (it + ChatMessage(nextId++, role, text, action = action, includeInAiHistory = includeInAiHistory)).takeLast(MAX_HISTORY) }
    }

    companion object {
        const val MAX_INPUT = 500
        private const val MAX_HISTORY = 60
        private const val HOLD = "assistant"
        private const val MIN_CONFIDENCE = 0.3
        private const val NO_TRACK = "Ich finde gerade keinen laufenden Titel."
        /** Für das Zerlegen von Mehrfachbefehlen zählen nur sichere Konnektor-Treffer. */
        private const val SPLIT_CONFIDENCE = 0.7
        /** Anschlussfragen beziehen sich nur auf Anfragen der letzten 5 Minuten. */
        private const val CONTEXT_MS = 5 * 60_000L
        private const val MAX_CONVERSATION_TURNS = 12
        const val THINKING_TEXT = "…"
        private val confirmWords = listOf("ja", "ja bitte", "ok", "okay", "mach", "mach das", "ausführen", "senden", "los", "jawohl", "genau")
        private val cancelWords = listOf("nein", "nein danke", "abbrechen", "stopp", "stop", "lass", "vergiss es")

        fun factory(c: AppContainer) = viewModelFactory { initializer { AssistantViewModel(c) } }
    }
}
