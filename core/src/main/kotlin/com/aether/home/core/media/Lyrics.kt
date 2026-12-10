package com.aether.home.core.media

/** Eine Zeile Songtext mit Startzeit (ms). Bei ungetimten Texten ist [timeMs] -1. */
data class LyricLine(val timeMs: Long, val text: String)

data class Lyrics(val lines: List<LyricLine>, val synced: Boolean, val instrumental: Boolean = false)

/** LRC-Format („[01:23.45] Text“) lesen und die aktuelle Zeile finden. Reine Logik, unit-getestet. */
object Lrc {
    private val tag = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]")

    fun parse(lrc: String): List<LyricLine> {
        val out = mutableListOf<LyricLine>()
        for (raw in lrc.lineSequence()) {
            val times = tag.findAll(raw).toList()
            if (times.isEmpty()) continue
            val text = raw.substring(times.last().range.last + 1).trim()
            for (t in times) {
                val (m, s, frac) = t.destructured
                val ms = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
                out += LyricLine(m.toLong() * 60_000 + s.toLong() * 1_000 + ms, text)
            }
        }
        return out.sortedBy { it.timeMs }
    }

    fun plain(text: String): List<LyricLine> = text.lines().map { LyricLine(-1, it.trim()) }

    /** Index der Zeile, die bei [positionMs] läuft (-1 = vor der ersten Zeile). */
    fun indexAt(lines: List<LyricLine>, positionMs: Long): Int {
        var lo = 0; var hi = lines.lastIndex; var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }
}
