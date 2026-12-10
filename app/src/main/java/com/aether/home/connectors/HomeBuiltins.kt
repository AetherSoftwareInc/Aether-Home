package com.aether.home.connectors

import com.aether.home.core.household.Durations
import com.aether.home.household.SleepTimer
import com.aether.home.system.ActivityBridge
import com.aether.home.system.UiEvent

/** Fähigkeiten seit 0.9.20: Aethers Kamera, Fotos, Songtext, Einschlaf-Timer, Briefing (Store-Skills). */
class HomeBuiltins(
    private val bridge: ActivityBridge,
    private val sleepTimer: SleepTimer,
    private val link: com.aether.home.sync.LocalLink,
    private val briefing: suspend () -> String,
) {
    companion object {
        val SUPPORTED = setOf("screen.camera", "screen.gallery", "screen.lyrics", "sleep.start", "sleep.cancel", "briefing.now", "fastdrop.open", "fastdrop.send")
    }

    suspend fun run(name: String, call: ActionCall): ActionResult? = when (name) {
        "screen.camera" -> { bridge.emit(UiEvent.OPEN_CAMERA); ActionResult.Done("Kamera ist offen.") }
        "screen.gallery" -> { bridge.emit(UiEvent.OPEN_GALLERY); ActionResult.Done("Hier sind die Fotos.") }
        "screen.lyrics" -> { bridge.emit(UiEvent.OPEN_LYRICS); ActionResult.Done("Hier ist der Songtext.") }
        "sleep.start" -> if (Regex("^(aus|stopp?|stoppen|abbrechen|beenden)$", RegexOption.IGNORE_CASE).matches(call.arg("duration").trim())) {
            ActionResult.Done(if (sleepTimer.cancel()) "Einschlaf-Timer ist aus." else "Es läuft kein Einschlaf-Timer.")
        } else {
            val secs = Durations.parse(call.arg("duration")) ?: call.arg("setting.default_minutes").toLongOrNull()?.times(60) ?: 30 * 60L
            sleepTimer.start(secs)
            ActionResult.Done("Okay, in ${Durations.speak(secs)} blende ich die Musik langsam aus.")
        }
        "sleep.cancel" -> ActionResult.Done(if (sleepTimer.cancel()) "Einschlaf-Timer ist aus." else "Es läuft kein Einschlaf-Timer.")
        "briefing.now" -> ActionResult.Done(briefing())
        "fastdrop.open" -> { bridge.emit(UiEvent.OPEN_DROP); ActionResult.Done("Fast Drop ist offen.") }
        "fastdrop.send" -> {
            val text = call.arg("text").trim()
            if (text.isBlank()) ActionResult.Failed("Was soll ich schicken?")
            else { link.sendItems(null, listOf(com.aether.home.sync.Outgoing.Text(text))); bridge.emit(UiEvent.OPEN_DROP); ActionResult.Done("Schicke ich rüber.") }
        }
        else -> null
    }
}
