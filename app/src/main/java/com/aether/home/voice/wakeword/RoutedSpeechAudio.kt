package com.aether.home.voice.wakeword

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import kotlin.concurrent.thread

/** Übergibt PCM aus dem ausgewählten Mikrofon an den Android-Spracherkenner. */
internal class RoutedSpeechAudio private constructor(
    private val record: AudioRecord,
    private val expectedDevice: Int,
    val input: ParcelFileDescriptor,
    private val output: ParcelFileDescriptor,
) {
    @Volatile private var closed = false
    private var started = false

    fun start(onError: () -> Unit) {
        started = true
        thread(name = "AetherSpeechInput", isDaemon = true) {
            try {
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                val frame = ByteArray(640)
                val fd = output.fileDescriptor
                val poll = StructPollfd().apply {
                    this.fd = fd
                    events = OsConstants.POLLOUT.toShort()
                }
                val start = SystemClock.elapsedRealtime()
                while (!closed && SystemClock.elapsedRealtime() - start < 13_000L) {
                    val count = record.read(frame, 0, frame.size)
                    check(count >= 0)
                    val actualDevice = record.routedDevice
                    if (SystemClock.elapsedRealtime() - start >= 250L) check(actualDevice?.id == expectedDevice)
                    if (count > 0) {
                        val ready = Os.poll(arrayOf(poll), 200)
                        if (ready > 0 && poll.revents.toInt() and OsConstants.POLLOUT != 0) {
                            Os.write(fd, frame, 0, count)
                        } else if (SystemClock.elapsedRealtime() - start >= 2_500L) {
                            error("Spracherkenner liest den Mikrofoneingang nicht")
                        }
                    }
                }
            } catch (_: Exception) {
                if (!closed) onError()
            } finally {
                runCatching { record.stop() }
                record.release()
                runCatching { output.close() }
            }
        }
    }

    fun close() {
        closed = true
        runCatching { input.close() }
        if (!started) {
            runCatching { output.close() }
            record.release()
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000

        @SuppressLint("MissingPermission")
        fun open(device: AudioDeviceInfo): RoutedSpeechAudio? {
            val channel = AudioFormat.CHANNEL_IN_MONO
            val format = AudioFormat.ENCODING_PCM_16BIT
            val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, channel, format)
            if (min <= 0) return null
            val record = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, channel, format, maxOf(1280, min * 2))
            }.getOrNull() ?: return null
            return try {
                check(record.state == AudioRecord.STATE_INITIALIZED && record.setPreferredDevice(device))
                val (input, output) = ParcelFileDescriptor.createPipe()
                RoutedSpeechAudio(record, device.id, input, output)
            } catch (_: Exception) {
                record.release()
                null
            }
        }
    }
}
