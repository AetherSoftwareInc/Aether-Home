package com.aether.home.voice

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.aether.home.core.ai.MicSource
import com.aether.home.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * BLUETOOTH-AUDIO-ROUTING
 *
 * BOX-MODUS (Standard, [MicSource.BUILTIN]):
 *   Spracheingabe und Wake-Word immer über das eingebaute Mikrofon ([AudioDeviceInfo.TYPE_BUILTIN_MIC]
 *   als bevorzugtes Gerät der Aufnahme). Aether startet NIE den Bluetooth-Freisprechmodus (SCO/HFP) –
 *   eine verbundene Box spielt Antworten und Musik daher weiter in voller A2DP-Qualität.
 *
 * KOPFHÖRER-MODUS ([MicSource.HEADSET]):
 *   Ist ein Headset mit Mikrofon verbunden, wird es nur für die Dauer des Zuhörens als
 *   Kommunikationsgerät gesetzt und danach sofort wieder freigegeben (zurück zu A2DP).
 *
 * Verbinden/Trennen während einer Aufnahme wird über [AudioDeviceCallback] abgefangen:
 * fällt das Headset weg, geht es ohne Hänger mit dem eingebauten Mikrofon weiter.
 */
class AudioRouter(context: Context, settings: SettingsRepository, scope: CoroutineScope) {

    private val am = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    @Volatile var source: MicSource = MicSource.BUILTIN
        private set
    @Volatile private var capturing = false
    @Volatile private var scoStartedByUs = false

    private val _bluetoothConnected = MutableStateFlow(false)
    /** Ist gerade ein Bluetooth-Audiogerät verbunden (Box oder Headset)? */
    val bluetoothConnected: StateFlow<Boolean> = _bluetoothConnected.asStateFlow()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = onDevicesChanged()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = onDevicesChanged()
    }

    init {
        scope.launch { settings.settings.collect { s -> if (s.micSource != source) { source = s.micSource; if (capturing) applyForCapture() } } }
        runCatching { am.registerAudioDeviceCallback(callback, main) }
        onDevicesChanged()
    }

    /** Eingebautes Mikrofon (für [android.media.AudioRecord.setPreferredDevice]). */
    fun builtInMic(): AudioDeviceInfo? =
        am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }

    /** Bevorzugtes Aufnahmegerät für eigene Aufnahmen (Wake-Word): im Box-Modus immer das eingebaute Mikrofon. */
    fun preferredInput(): AudioDeviceInfo? = when (source) {
        MicSource.BUILTIN -> builtInMic()
        MicSource.HEADSET -> headsetMicInput() ?: builtInMic()
    }

    private fun headsetMicInput(): AudioDeviceInfo? =
        am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || isBleHeadset(it) }

    private fun isBleHeadset(d: AudioDeviceInfo) = Build.VERSION.SDK_INT >= 31 && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET

    /** Vor dem Zuhören (Spracherkennung) aufrufen. */
    fun beginCapture() {
        capturing = true
        main.post { applyForCapture() }
    }

    /** Nach dem Zuhören: Kommunikationsgerät freigeben → Ausgabe wieder in A2DP-Qualität. */
    fun endCapture() {
        capturing = false
        main.post { releaseCommunicationDevice() }
    }

    private fun applyForCapture() {
        when (source) {
            MicSource.BUILTIN -> {
                // Niemals SCO: falls eine andere App/ein früherer Lauf es aktiviert hat, zurücksetzen.
                releaseCommunicationDevice()
                if (Build.VERSION.SDK_INT >= 31) {
                    am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE || it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                        ?.let { /* Standardweg: kein Setzen nötig, System nutzt das eingebaute Mikrofon */ }
                }
            }
            MicSource.HEADSET -> {
                if (Build.VERSION.SDK_INT >= 31) {
                    val headset = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || isBleHeadset(it) }
                    if (headset != null) runCatching { am.setCommunicationDevice(headset) }.onFailure { Log.w(TAG, "Headset-Mikrofon nicht nutzbar: ${it.message}") }
                    else releaseCommunicationDevice()
                } else {
                    @Suppress("DEPRECATION")
                    if (headsetMicInput() != null && am.isBluetoothScoAvailableOffCall) {
                        runCatching { am.startBluetoothSco(); am.isBluetoothScoOn = true; scoStartedByUs = true }
                    }
                }
            }
        }
    }

    private fun releaseCommunicationDevice() {
        if (Build.VERSION.SDK_INT >= 31) {
            runCatching { am.clearCommunicationDevice() }
        } else if (scoStartedByUs) {
            @Suppress("DEPRECATION")
            runCatching { am.isBluetoothScoOn = false; am.stopBluetoothSco() }
            scoStartedByUs = false
        }
    }

    private fun onDevicesChanged() {
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        _bluetoothConnected.value = outputs.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= 31 && (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
        // Während einer Aufnahme neu entscheiden (z. B. Headset getrennt → eingebautes Mikrofon).
        if (capturing) applyForCapture()
    }

    companion object { private const val TAG = "AetherAudio" }
}
