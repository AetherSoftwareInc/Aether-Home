package com.aether.home.voice.tts

/**
 * Austauschbare Sprachsynthese. Implementierungen:
 *  - [SystemTtsEngine]   – Android-TextToSpeech, wählt automatisch die beste Offline-Stimme (Fallback)
 *  - [NeuralVoiceEngine] – heruntergeladene Piper/VITS-Stimmpakete (PLATZHALTER: sherpa-onnx)
 *
 * Weitere Engines (z. B. eine Cloud-TTS) lassen sich hier einhängen, ohne UI-Code zu ändern.
 */
interface VoiceEngine {
    val id: String

    /** Lädt Modell/Engine. `false` => der [VoiceController] fällt auf die System-Stimme zurück. */
    suspend fun prepare(): Boolean

    /** Spricht [text] und kehrt erst nach Ende der Wiedergabe zurück (abbrechbar per Coroutine-Cancel). */
    suspend fun speak(text: String, rate: Float)

    fun stop()

    fun release()
}
