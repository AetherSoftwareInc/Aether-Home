package com.aether.home.core.monitor

import com.aether.home.core.connectors.StoreSearch

/*
 * System- & Netzwerk-Monitor: Geräte im Heimnetz (NAS, PC, Server) per Port-Check prüfen.
 * Einstellung „hosts“: „NAS=192.168.1.10:5000, PC=192.168.1.20:3389, Server=server.local“
 * (ohne Port: 80, dann 443, dann 22 werden versucht).
 */
data class HostTarget(val name: String, val host: String, val port: Int?)

data class HostStatus(val target: HostTarget, val online: Boolean, val latencyMs: Long?, val port: Int?)

object HostTargets {
    val DEFAULT_PORTS = listOf(80, 443, 22, 445)

    fun parse(text: String): List<HostTarget> = text.split(',', ';', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { entry ->
            val name = entry.substringBefore('=', "").trim()
            val addr = entry.substringAfter('=').trim().removePrefix("http://").removePrefix("https://").substringBefore('/')
            if (addr.isEmpty() || addr.any { it.isWhitespace() }) return@mapNotNull null
            val (host, port) = if (addr.startsWith("[")) {
                addr.substringAfter('[').substringBefore(']') to addr.substringAfter("]:", "").toIntOrNull()
            } else if (addr.count { it == ':' } == 1) {
                addr.substringBefore(':') to addr.substringAfter(':').toIntOrNull()
            } else addr to null
            if (host.isEmpty() || (port != null && port !in 1..65535)) return@mapNotNull null
            HostTarget(name.ifEmpty { host }, host, port)
        }
        .distinctBy { it.name.lowercase() }
        .take(16)

    /** „Ist mein NAS online?“ → passendes Ziel (Name enthält das Wort). */
    fun find(query: String, targets: List<HostTarget>): HostTarget? {
        val q = StoreSearch.fold(query).split(' ').filter { it.length >= 2 && it !in setOf("ist", "mein", "meine", "der", "die", "das", "online", "erreichbar", "an") }
        if (q.isEmpty()) return null
        return targets.firstOrNull { t -> val n = StoreSearch.fold(t.name); q.any { n == it } }
            ?: targets.firstOrNull { t -> val n = StoreSearch.fold(t.name); q.any { n.contains(it) || it.contains(n) } }
    }

    fun line(s: HostStatus): String =
        if (s.online) "🟢 ${s.target.name}: online" + (s.latencyMs?.let { " ($it ms)" } ?: "")
        else "🔴 ${s.target.name}: nicht erreichbar"
}

data class DeviceVitals(
    val ramUsedMb: Long,
    val ramTotalMb: Long,
    val batteryPercent: Int?,
    val charging: Boolean,
    val batteryTempC: Float?,
    val batteryHealth: String?,
    val thermal: String?,
    val appMemMb: Long?,
)

object Vitals {
    fun lines(v: DeviceVitals): List<String> = buildList {
        val pct = if (v.ramTotalMb > 0) (v.ramUsedMb * 100 / v.ramTotalMb) else 0
        add("RAM: ${v.ramUsedMb} / ${v.ramTotalMb} MB belegt ($pct %)")
        v.appMemMb?.let { add("Aether selbst: $it MB") }
        v.batteryPercent?.let { add("Akku: $it %" + if (v.charging) " (lädt)" else "") }
        v.batteryTempC?.let { add("Akku-Temperatur: ${"%.1f".format(it)} °C") }
        v.batteryHealth?.let { add("Akku-Zustand: $it") }
        v.thermal?.let { add("Wärme: $it") }
    }

    fun spoken(v: DeviceVitals): String = buildString {
        val pct = if (v.ramTotalMb > 0) (v.ramUsedMb * 100 / v.ramTotalMb) else 0
        append("Arbeitsspeicher zu $pct Prozent belegt.")
        v.batteryPercent?.let { append(" Akku $it Prozent" + if (v.charging) ", lädt." else ".") }
        v.batteryTempC?.let { append(" Temperatur ${Math.round(it)} Grad.") }
        if (v.thermal != null && v.thermal != "normal") append(" Das Gerät ist ${v.thermal}.")
    }
}
