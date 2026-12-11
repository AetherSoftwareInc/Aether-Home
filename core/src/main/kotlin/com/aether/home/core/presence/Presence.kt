package com.aether.home.core.presence

import kotlin.math.abs

/**
 * Sehr sparsame Bewegungserkennung für die Anwesenheit im Raum.
 *
 * Datenschutz: Es werden KEINE Bilder gespeichert, übertragen oder ausgewertet, wer zu sehen ist.
 * Aus jedem Kamerabild (nur Helligkeitskanal Y, niedrige Auflösung) werden 32×24 Mittelwerte
 * gebildet und mit dem vorigen Bild verglichen. Das Ergebnis ist nur eine Zahl 0..1
 * („wie viel hat sich bewegt“). Globale Helligkeitsänderungen (Licht an/aus) werden herausgerechnet.
 */
class MotionDetector(
    private val gridW: Int = 32,
    private val gridH: Int = 24,
    /** Ab dieser Helligkeitsänderung (0..255) gilt eine Zelle als „bewegt“. */
    private val cellThreshold: Int = 14,
) {
    private var previous: IntArray? = null

    /**
     * @param luma Y-Ebene (ein Byte pro Pixel), [rowStride]/[pixelStride] wie von der Kamera geliefert.
     * @return Anteil bewegter Zellen 0..1 (beim ersten Bild 0).
     */
    fun feed(luma: ByteArray, width: Int, height: Int, rowStride: Int = width, pixelStride: Int = 1): Float {
        val cells = IntArray(gridW * gridH)
        val counts = IntArray(gridW * gridH)
        // Nur jedes n-te Pixel lesen (ca. 2 Stichproben je Zelle und Richtung): genügt völlig und spart CPU.
        val step = maxOf(1, minOf(width / gridW, height / gridH) / 2)
        var y = 0
        while (y < height) {
            val cy = y * gridH / height
            val rowBase = y * rowStride
            var x = 0
            while (x < width) {
                val idx = rowBase + x * pixelStride
                if (idx < luma.size) {
                    val cell = cy * gridW + x * gridW / width
                    cells[cell] += luma[idx].toInt() and 0xFF
                    counts[cell]++
                }
                x += step
            }
            y += step
        }
        for (i in cells.indices) if (counts[i] > 0) cells[i] /= counts[i]
        val prev = previous
        previous = cells
        if (prev == null) return 0f

        // Globale Helligkeitsverschiebung herausrechnen (Licht an, Wolke vor der Sonne …).
        var globalDelta = 0L
        var n = 0
        for (i in cells.indices) if (counts[i] > 0) { globalDelta += cells[i] - prev[i]; n++ }
        val shift = if (n == 0) 0 else (globalDelta / n).toInt()

        var moved = 0
        var sampled = 0
        for (i in cells.indices) {
            if (counts[i] == 0) continue
            sampled++
            if (abs(cells[i] - prev[i] - shift) > cellThreshold) moved++
        }
        return if (sampled == 0) 0f else moved.toFloat() / sampled
    }

    fun reset() {
        previous = null
    }
}

/**
 * Zustandsautomat „anwesend/abwesend“ mit Entprellung:
 *  - anwesend, sobald in mindestens 2 der letzten 4 Messungen Bewegung war
 *  - abwesend, wenn [absenceTimeoutMs] lang keine Bewegung erkannt wurde
 */
class PresenceTracker(
    var absenceTimeoutMs: Long,
    private val motionThreshold: Float = 0.02f,
    startPresentAtMs: Long,
) {
    enum class State { PRESENT, ABSENT }
    enum class Event { BECAME_PRESENT, BECAME_ABSENT }

    var state: State = State.PRESENT
        private set
    var lastMotionAtMs: Long = startPresentAtMs
        private set
    /** Zeitpunkt der letzten bestätigten Bewegung (auch wenn sie im Abwesend-Zustand nicht geweckt hat). */
    var lastConfirmedMotionAtMs: Long = 0
        private set
    private val recent = ArrayDeque<Boolean>()

    /**
     * Personenerkennung aktiv: Im Abwesend-Zustand weckt Bewegung allein nicht mehr (Haustier, Vorhang, Licht),
     * erst eine erkannte Person über [onPersonCheck]. Anwesend bleibt man auch ohne Bewegung, solange eine Person im Bild ist.
     */
    var requirePerson: Boolean = false

    /** @return ein Ereignis bei Zustandswechsel, sonst null. */
    fun onMeasurement(motion: Float, nowMs: Long): Event? {
        val moving = motion >= motionThreshold
        recent.addLast(moving)
        while (recent.size > 4) recent.removeFirst()
        val confirmedMotion = recent.count { it } >= 2
        if (confirmedMotion) lastConfirmedMotionAtMs = nowMs
        if (confirmedMotion && (state == State.PRESENT || !requirePerson)) lastMotionAtMs = nowMs

        return when (state) {
            State.PRESENT -> if (nowMs - lastMotionAtMs >= absenceTimeoutMs) {
                state = State.ABSENT
                Event.BECAME_ABSENT
            } else {
                null
            }
            State.ABSENT -> if (confirmedMotion && !requirePerson) {
                state = State.PRESENT
                Event.BECAME_PRESENT
            } else {
                null
            }
        }
    }

    /**
     * Ergebnis einer Personenprüfung: true = Person im Bild (zählt wie Bewegung, auch bei regungslosem Sitzen),
     * false = keine Person, null = unsicher (zu dunkel) – dann ändert sich nichts.
     */
    fun onPersonCheck(found: Boolean?, nowMs: Long): Event? = if (found == true) onUserActivity(nowMs) else null

    /**
     * Wann ein Einzelbild auf Personen geprüft werden soll (sparsam):
     * abwesend → nur direkt nach bestätigter Bewegung; anwesend → spätestens alle [stillIntervalMs], damit
     * regungsloses Sitzen nicht als „weg“ zählt, kurz bevor die Abwesenheit greifen würde.
     */
    fun wantsPersonCheck(nowMs: Long, lastCheckMs: Long, stillIntervalMs: Long = 120_000, minGapMs: Long = 10_000): Boolean {
        if (!requirePerson || nowMs - lastCheckMs < minGapMs) return false
        return when (state) {
            State.ABSENT -> lastConfirmedMotionAtMs > lastCheckMs
            State.PRESENT -> nowMs - lastMotionAtMs >= minOf(stillIntervalMs, absenceTimeoutMs / 2) && nowMs - lastCheckMs >= stillIntervalMs / 2
        }
    }

    /** Berührung o. Ä. zählt ebenfalls als Anwesenheit. */
    fun onUserActivity(nowMs: Long): Event? {
        lastMotionAtMs = nowMs
        if (state == State.ABSENT) {
            state = State.PRESENT
            return Event.BECAME_PRESENT
        }
        return null
    }
}
