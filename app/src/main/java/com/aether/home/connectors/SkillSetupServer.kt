package com.aether.home.connectors

import com.aether.home.core.connectors.SetupForm
import com.aether.home.core.sync.LinkProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

/**
 * Skill vom Handy aus einrichten: kleiner Einmal-Webserver im Heimnetz (zufälliger Port, zufälliges Token in der Adresse,
 * nur private Adressen, höchstens 5 Minuten, nach dem Speichern sofort aus). Der QR-Code enthält die Adresse.
 * Grenze: Die Übertragung ist HTTP im eigenen WLAN (das WLAN selbst ist verschlüsselt), deshalb nur kurz und nur auf Anfrage.
 */
class SkillSetupServer(private val connectors: ConnectorRepository, private val scope: CoroutineScope) {
    data class Session(val connectorId: String, val url: String)

    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session.asStateFlow()
    private val _saved = MutableSharedFlow<String>(extraBufferCapacity = 2)
    /** Name des Skills, sobald vom Handy gespeichert wurde. */
    val saved: SharedFlow<String> = _saved.asSharedFlow()

    private var server: ServerSocket? = null
    private var job: Job? = null

    fun start(connectorId: String): Session? {
        stop()
        connectors.get(connectorId) ?: return null
        val ip = localIp() ?: return null
        val token = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val socket = runCatching { ServerSocket(0, 4, InetAddress.getByName(ip)) }.getOrNull() ?: return null
        server = socket
        val s = Session(connectorId, "http://$ip:${socket.localPort}/s/$token")
        _session.value = s
        job = scope.launch(Dispatchers.IO) {
            withTimeoutOrNull(5 * 60_000L) {
                while (isActive && !socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    val done = runCatching { client.use { handle(it, connectorId, token) } }.getOrDefault(false)
                    if (done) break
                }
            }
            stop()
        }
        return s
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        _session.value = null
        val j = job
        job = null
        j?.cancel() // auch aus dem eigenen Job heraus unkritisch: danach wird nichts mehr ausgesetzt
    }

    /** true = gespeichert, Server kann aus. */
    private fun handle(socket: Socket, connectorId: String, token: String): Boolean {
        socket.soTimeout = 15_000
        if (!LinkProtocol.isPrivateAddress(socket.inetAddress.hostAddress.orEmpty())) return respond(socket.getOutputStream(), 403, "Nur im Heimnetz.").let { false }
        val input = BufferedInputStream(socket.getInputStream())
        val requestLine = readLine(input) ?: return false
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val parts = requestLine.split(' ')
        val method = parts.getOrNull(0).orEmpty()
        val path = parts.getOrNull(1).orEmpty()
        val out = socket.getOutputStream()
        if (path != "/s/$token") { respond(out, 404, "Nicht gefunden."); return false }
        val connector = connectors.get(connectorId) ?: run { respond(out, 410, "Skill nicht mehr installiert."); return true }
        return when (method) {
            "GET" -> { respond(out, 200, SetupForm.html(connector.manifest, connector::setting, token), html = true); false }
            "POST" -> {
                val length = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 64_000) ?: 0
                val body = ByteArray(length)
                var read = 0
                while (read < length) { val n = input.read(body, read, length - read); if (n < 0) break; read += n }
                val values = SetupForm.parse(String(body, 0, read, Charsets.UTF_8), connector.manifest)
                runBlocking { values.forEach { (k, v) -> connectors.setSetting(connectorId, k, v) } }
                respond(out, 200, SetupForm.DONE_HTML, html = true)
                _saved.tryEmit(connector.manifest.name)
                true
            }
            else -> { respond(out, 405, "Nicht erlaubt."); false }
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 8_000) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun respond(out: OutputStream, code: Int, body: String, html: Boolean = false) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $code OK\r\nContent-Type: ${if (html) "text/html" else "text/plain"}; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.UTF_8)); out.write(bytes); out.flush()
    }

    private fun localIp(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .map { it.hostAddress.orEmpty() }
            .firstOrNull { LinkProtocol.isPrivateAddress(it) && !it.startsWith("127.") && !it.startsWith("169.254.") }
    }.getOrNull()
}
