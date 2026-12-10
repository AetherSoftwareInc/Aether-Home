package com.aether.home.sync

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Sprach-Durchsagen: kurze Aufnahme (AAC/M4A, max. 15 s, 32 kbit/s ≈ 60 KB) auf dem Handy,
 * Wiedergabe auf dem Dashboard über das aktive Ausgabegerät (z. B. Bluetooth-Box).
 */
class IntercomAudio(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var player: MediaPlayer? = null

    val isRecording: Boolean get() = recorder != null

    fun startRecording(): Boolean {
        stopRecording(discard = true)
        val f = File(context.cacheDir, "intercom_${System.currentTimeMillis()}.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(32_000)
            r.setAudioChannels(1)
            r.setMaxDuration(MAX_MS)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            file = f
            true
        }.getOrElse {
            runCatching { r.release() }
            f.delete()
            false
        }
    }

    /** Beendet die Aufnahme; liefert die Datei (oder null bei Abbruch/zu kurz). */
    fun stopRecording(discard: Boolean = false): File? {
        val r = recorder ?: return null
        recorder = null
        val ok = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        val f = file
        file = null
        if (discard || !ok || f == null || f.length() < 1_000) { f?.delete(); return null }
        return f
    }

    /** Spielt eine Durchsage ab und wartet bis zum Ende (max. 30 s). */
    suspend fun play(f: File) {
        val done = CompletableDeferred<Unit>()
        withContext(Dispatchers.Main) {
            player?.release()
            val p = MediaPlayer()
            player = p
            runCatching {
                p.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
                p.setDataSource(f.absolutePath)
                p.setOnCompletionListener { done.complete(Unit) }
                p.setOnErrorListener { _, _, _ -> done.complete(Unit); true }
                p.prepare()
                p.start()
            }.onFailure { done.complete(Unit) }
        }
        withTimeoutOrNull(30_000) { done.await() }
        withContext(Dispatchers.Main) { player?.release(); player = null }
        f.delete() // Durchsagen werden nicht aufbewahrt
    }

    companion object {
        const val MAX_MS = 15_000
    }
}
