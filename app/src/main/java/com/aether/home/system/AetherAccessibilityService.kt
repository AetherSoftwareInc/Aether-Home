package com.aether.home.system

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference

/**
 * Optionale Bedienungshilfe (Nutzer schaltet sie selbst in Android ein).
 *  - Automatisches Senden: NUR wenn Aether es nach Bestätigung „scharf“ geschaltet hat ([armSend]) –
 *    tippt einmal auf den Senden-Knopf der Ziel-App und ist dann wieder passiv. Zeitlimit 25 s.
 *  - Bildschirm sperren ohne Geräteadministrator (Android 9+).
 * Liest keine Chat-Inhalte, speichert nichts; reagiert laut Konfiguration nur auf WhatsApp/Messenger.
 */
class AetherAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = WeakReference(this)
    }

    override fun onDestroy() {
        if (instance?.get() === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val target = armedPackage ?: return
        if (SystemClock.elapsedRealtime() > armedUntil) { disarm(); return }
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != target) return
        val root = rootInActiveWindow ?: return
        val button = findSendButton(root, pkg) ?: return
        if (button.isEnabled && button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            sentCount++
            // Bei Datei-Freigaben folgt manchmal ein zweiter Bildschirm (Vorschau → Chat): bis zu 2 Klicks.
            if (sentCount >= maxClicks) disarm()
        }
    }

    private fun findSendButton(root: AccessibilityNodeInfo, pkg: String): AccessibilityNodeInfo? {
        for (id in listOf("$pkg:id/send", "$pkg:id/send_btn", "$pkg:id/send_button")) {
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isVisibleToUser }?.let { return clickable(it) }
        }
        for (label in listOf("Senden", "Send")) {
            root.findAccessibilityNodeInfosByText(label).firstOrNull { n ->
                n.isVisibleToUser && (n.contentDescription?.toString().equals(label, true) || n.text?.toString().equals(label, true))
            }?.let { return clickable(it) }
        }
        return null
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo {
        var cur: AccessibilityNodeInfo? = n
        repeat(3) { if (cur?.isClickable == true) return cur!!; cur = cur?.parent }
        return n
    }

    companion object {
        @Volatile private var instance: WeakReference<AetherAccessibilityService>? = null
        @Volatile private var armedPackage: String? = null
        @Volatile private var armedUntil = 0L
        @Volatile private var sentCount = 0
        @Volatile private var maxClicks = 1

        val isRunning: Boolean get() = instance?.get() != null

        /** Nach Bestätigung durch den Nutzer: beim nächsten Senden-Knopf in [pkg] einmal tippen. */
        fun armSend(pkg: String, clicks: Int = 1, timeoutMs: Long = 25_000): Boolean {
            if (!isRunning) return false
            armedPackage = pkg
            sentCount = 0
            maxClicks = clicks.coerceIn(1, 2)
            armedUntil = SystemClock.elapsedRealtime() + timeoutMs
            return true
        }

        fun disarm() {
            armedPackage = null
            sentCount = 0
        }

        /** Bildschirmfoto für „Erklär mir den Bildschirm“ (Android 11+). Nur im Speicher, nie gespeichert. */
        suspend fun screenshot(): android.graphics.Bitmap? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
            val s = instance?.get() ?: return null
            return kotlinx.coroutines.withTimeoutOrNull(5_000) {
                kotlinx.coroutines.suspendCancellableCoroutine<android.graphics.Bitmap?> { cont ->
                    s.takeScreenshot(
                        android.view.Display.DEFAULT_DISPLAY,
                        s.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                                val buffer = result.hardwareBuffer
                                val hw = android.graphics.Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                val soft = hw?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                                hw?.recycle()
                                buffer.close()
                                if (cont.isActive) cont.resumeWith(Result.success(soft))
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resumeWith(Result.success(null))
                            }
                        },
                    )
                }
            }
        }

        fun lockScreen(): Boolean {
            val s = instance?.get() ?: return false
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            return s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        }
    }
}
