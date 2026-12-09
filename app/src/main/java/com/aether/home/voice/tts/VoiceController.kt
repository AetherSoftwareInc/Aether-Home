package com.aether.home.voice.tts

import android.content.Context
import com.aether.home.core.tts.SpeechTextPreprocessor
import com.aether.home.data.SYSTEM_VOICE_ID
import com.aether.home.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Zentrale Sprachausgabe: wählt die Engine anhand der Einstellungen, fällt bei Problemen
 * automatisch auf die System-Stimme zurück und spricht Texte satzweise (schneller Start).
 */
class VoiceController(
    context: Context,
    private val packs: VoicePackManager,
    settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    private val system = SystemTtsEngine(context)
    private var engine: VoiceEngine = system
    private val engineMutex = Mutex()
    @Volatile private var rate = 1.0f
    private var job: Job? = null

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val _activeVoiceLabel = MutableStateFlow("System-Stimme")
    val activeVoiceLabel: StateFlow<String> = _activeVoiceLabel.asStateFlow()

    init {
        scope.launch {
            settings.settings.map { it.voiceId to it.speechRate }.distinctUntilChanged().collect { (id, r) ->
                rate = r
                switchTo(id)
            }
        }
    }

    suspend fun switchTo(voiceId: String) = engineMutex.withLock {
        val candidate = if (voiceId == SYSTEM_VOICE_ID) null else packs.createEngine(voiceId)
        val next = if (candidate != null && candidate.prepare()) candidate else system
        if (next !== engine) {
            engine.stop()
            if (engine !== system) engine.release()
            engine = next
        }
        _activeVoiceLabel.value = when {
            next !== system -> packs.catalog.firstOrNull { it.id == voiceId }?.displayName ?: voiceId
            candidate != null -> "System-Stimme (Fallback – neuronale Engine nicht eingebunden)"
            else -> "System-Stimme"
        }
    }

    fun say(text: String) {
        job?.cancel()
        job = scope.launch {
            _speaking.value = true
            try {
                engineMutex.withLock {
                    val e = engine
                    if (e === system && !system.prepare()) return@withLock
                    val prepared = SpeechTextPreprocessor.prepare(text)
                    for (chunk in SpeechTextPreprocessor.chunks(prepared)) e.speak(chunk, rate)
                }
            } finally {
                _speaking.value = false
            }
        }
    }

    fun stop() {
        job?.cancel()
        engine.stop()
    }
}
