package com.aether.home.household

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Einschlaf-Timer: nach Ablauf wird die Musik über eine Minute langsam leiser, dann angehalten. */
class SleepTimer(context: Context, private val scope: CoroutineScope, private val stopRadio: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var job: Job? = null
    private val _endsAt = MutableStateFlow(0L)
    /** Zeitpunkt (ms), an dem die Musik ausgeht; 0 = kein Timer. */
    val endsAt: StateFlow<Long> = _endsAt.asStateFlow()

    fun start(seconds: Long, fadeSeconds: Int = 60) {
        cancel()
        _endsAt.value = System.currentTimeMillis() + seconds * 1000
        job = scope.launch {
            delay((seconds * 1000 - fadeSeconds * 1000L).coerceAtLeast(0))
            val stream = AudioManager.STREAM_MUSIC
            val original = audio.getStreamVolume(stream)
            val steps = original.coerceAtLeast(1)
            for (i in steps downTo 1) {
                runCatching { audio.setStreamVolume(stream, i - 1, 0) }
                delay(fadeSeconds * 1000L / steps)
            }
            runCatching {
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
                audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
            }
            stopRadio()
            delay(1_500)
            runCatching { audio.setStreamVolume(stream, original, 0) } // für morgen wieder normal
            _endsAt.value = 0
        }
    }

    fun cancel(): Boolean {
        val was = job?.isActive == true
        job?.cancel(); job = null
        _endsAt.value = 0
        return was
    }
}
