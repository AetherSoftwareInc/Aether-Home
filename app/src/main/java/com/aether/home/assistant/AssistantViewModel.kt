package com.aether.home.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aether.home.core.moderation.ModerationVerdict
import com.aether.home.di.AppContainer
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

/**
 * Ablauf einer Anfrage:
 *   Eingabe (Text/Sprache) -> Moderation (Eingabe) -> AssistantBrain -> Moderation (Antwort) -> Anzeige + TTS
 */
class AssistantViewModel(private val c: AppContainer) : ViewModel() {

    private var nextId = 1L
    private val _messages = MutableStateFlow(
        listOf(ChatMessage(0, ChatMessage.Role.AETHER, "Hallo, ich bin Aether. Schreib mir oder sag „Aether“.")),
    )
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _status = MutableStateFlow(AssistantStatus.IDLE)
    val status: StateFlow<AssistantStatus> = _status.asStateFlow()

    private var job: Job? = null

    init {
        viewModelScope.launch {
            c.wakeWord.events.collect { event ->
                c.idle.onUserActivity() // beendet ggf. den Bildschirmschoner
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
    }

    fun submit(text: String) {
        val clean = text.trim().take(MAX_INPUT)
        if (clean.isEmpty()) return

        val verdict = c.moderation.checkUserInput(clean)
        if (verdict is ModerationVerdict.Blocked) {
            // Der beanstandete Text wird bewusst NICHT angezeigt oder weitergegeben.
            append(ChatMessage.Role.NOTICE, "🛡 ${verdict.userMessage}")
            return
        }
        append(ChatMessage.Role.USER, clean)

        job?.cancel()
        job = viewModelScope.launch {
            _status.value = AssistantStatus.THINKING
            val reply = try {
                c.brain.reply(clean, _messages.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Entschuldige, dabei ist ein Fehler aufgetreten."
            }
            val safe = when (c.moderation.checkAssistantOutput(reply)) {
                is ModerationVerdict.Blocked -> "Diese Antwort wurde vom Inhaltsfilter zurückgehalten."
                ModerationVerdict.Allowed -> reply
            }
            append(ChatMessage.Role.AETHER, safe)
            _status.value = AssistantStatus.IDLE
            c.voice.say(safe)
        }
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

    private fun append(role: ChatMessage.Role, text: String) {
        // Verlauf begrenzen: konstanter Speicherbedarf, auch bei langem Betrieb als Wand-Display.
        _messages.update { (it + ChatMessage(nextId++, role, text)).takeLast(MAX_HISTORY) }
    }

    companion object {
        const val MAX_INPUT = 500
        private const val MAX_HISTORY = 60
        private const val HOLD = "assistant"

        fun factory(c: AppContainer) = viewModelFactory { initializer { AssistantViewModel(c) } }
    }
}
