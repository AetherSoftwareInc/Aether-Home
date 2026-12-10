package com.aether.home.system

import com.aether.home.data.SettingsRepository
import com.aether.home.household.HouseholdRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Fokus-Modus („Starte 25 Minuten Fokus-Modus“): Countdown aufs Dashboard, „Nicht stören“ (falls erlaubt)
 * und ein Timer „Fokus“, der am Ende klingelt. Der Zustand liegt in den Einstellungen und überlebt Neustarts.
 */
class FocusController(
    private val settings: SettingsRepository,
    private val household: HouseholdRepository,
    private val system: SystemAccess,
    private val scope: CoroutineScope,
) {
    companion object { const val LABEL = "Fokus" }

    /** Ende der laufenden Fokus-Zeit (0 = aus). */
    val endsAt: StateFlow<Long> = settings.settings.map { it.focusEndsAt }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, 0L)

    private var watcher: Job? = null

    fun start() {
        scope.launch {
            val s = settings.current()
            if (s.focusEndsAt in 1..System.currentTimeMillis() || (s.focusEndsAt == 0L && s.focusDnd)) finish() else if (s.focusEndsAt > 0) watch(s.focusEndsAt)
        }
    }

    /** @return true, wenn „Nicht stören“ eingeschaltet werden konnte. */
    suspend fun begin(minutes: Int): Boolean {
        val end = System.currentTimeMillis() + minutes * 60_000L
        cancelFocusTimers()
        household.startTimer(minutes * 60L, LABEL)
        val dnd = system.setDoNotDisturb(true)
        settings.setFocus(end, dnd)
        watch(end)
        return dnd
    }

    suspend fun stop(): Boolean {
        val active = settings.current().focusEndsAt > System.currentTimeMillis()
        cancelFocusTimers()
        watcher?.cancel()
        watcher = null
        finish()
        return active
    }

    fun remainingMs(): Long = (endsAt.value - System.currentTimeMillis()).coerceAtLeast(0)

    private fun watch(end: Long) {
        watcher?.cancel()
        watcher = scope.launch {
            delay((end - System.currentTimeMillis()).coerceAtLeast(0))
            watcher = null
            finish()
        }
    }

    /** Nur Timer mit dem Namen „Fokus“ – nie fremde Timer. */
    private fun cancelFocusTimers() {
        household.state.value.timers.filter { it.label == LABEL }.forEach { household.cancelTimer(it.id) }
    }

    private suspend fun finish() {
        val s = settings.current()
        if (s.focusDnd) system.setDoNotDisturb(false)
        if (s.focusEndsAt != 0L || s.focusDnd) settings.setFocus(0L, false)
    }
}
