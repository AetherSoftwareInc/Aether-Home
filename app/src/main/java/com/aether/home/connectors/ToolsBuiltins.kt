package com.aether.home.connectors

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.aether.home.ai.CloudLlm
import com.aether.home.core.cards.AnswerCard
import com.aether.home.core.cards.CardKind
import com.aether.home.core.cloud.CloudMessage
import com.aether.home.core.media.RadioStation
import com.aether.home.core.tools.Language
import com.aether.home.core.tools.Remote
import com.aether.home.core.tools.Spotify
import com.aether.home.core.tools.Translate
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import com.aether.home.media.RadioRepository
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.coroutines.resume

/**
 * Fähigkeiten seit 0.9: PC-/Server-Remote (Wake-on-LAN, Webhooks, SSH aus fester Liste),
 * Spotify-Playlist & eigener Webradio-Stream, Übersetzer (Cloud-KI zuerst, offline ML Kit).
 */
class ToolsBuiltins(
    private val context: Context,
    private val http: HttpClient,
    private val cloud: CloudLlm,
    private val radio: RadioRepository,
    private val connectivity: ConnectivityMonitor,
    private val privateSpotify: PrivateSpotify,
    private val guestMode: () -> Boolean,
) {
    companion object {
        val SUPPORTED = setOf("remote.wake", "remote.webhook", "remote.ssh", "spotify.playlist", "spotify.play", "media.play_search", "radio.stream", "translate.text", "spotify.connect")
        private const val TAG = "AetherTools"
    }

    private val sshLock = Mutex()
    private val translateLock = Mutex()

    suspend fun run(name: String, call: ActionCall): ActionResult? = when (name) {
        "remote.wake" -> wake(call)
        "remote.webhook" -> webhook(call)
        "remote.ssh" -> ssh(call)
        "spotify.playlist" -> playlist(call)
        "spotify.play" -> spotifyPlay(call.arg("query"), playlist = call.arg("kind") == "playlist")
        "media.play_search" -> playSearch(call)
        "radio.stream" -> stream(call)
        "translate.text" -> translate(call)
        "spotify.connect" -> ActionResult.Done(
            when {
                guestMode() -> "Im Gastprofil kann ich kein Spotify-Konto verbinden."
                !privateSpotify.enabled -> PrivateSpotify.SETUP_HINT
                else -> privateSpotify.beginConnection()
            },
        )
        else -> null
    }

    // ───────────── Wake-on-LAN ─────────────

    private suspend fun wake(call: ActionCall): ActionResult {
        val raw = call.arg("setting.mac")
        val entries = Remote.entries(raw).ifEmpty { if (raw.isNotBlank()) listOf(com.aether.home.core.tools.NamedEntry("PC", raw)) else emptyList() }
        if (entries.isEmpty()) return ActionResult.NeedsSetup(call.connector.id, "Trag zuerst die MAC-Adresse deines PCs ein.")
        val target = Remote.pick(entries, call.arg("name")) ?: entries.first()
        val mac = Remote.parseMac(target.value) ?: return ActionResult.Failed("Die MAC-Adresse „${target.value}“ ist ungültig.")
        val broadcast = call.arg("setting.broadcast").ifBlank { "255.255.255.255" }
        if (broadcast != "255.255.255.255" && !Remote.isHomeHost(broadcast)) return ActionResult.Failed("Die Broadcast-Adresse muss im Heimnetz liegen.")
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val packet = Remote.magicPacket(mac)
                DatagramSocket().use { s ->
                    s.broadcast = true
                    val addr = InetAddress.getByName(broadcast)
                    // Port 9 und 7 – mehrfach, falls ein Paket verloren geht.
                    repeat(3) { for (port in intArrayOf(9, 7)) s.send(DatagramPacket(packet, packet.size, addr, port)) }
                }
                true
            }.getOrElse { Log.w(TAG, "WOL: ${it.message}"); false }
        }
        return if (ok) ActionResult.Done("${target.name} wird eingeschaltet.") else ActionResult.Failed("Das Weck-Signal konnte nicht gesendet werden – bin ich im selben WLAN?")
    }

    // ───────────── Webhook ─────────────

    private suspend fun webhook(call: ActionCall): ActionResult {
        val entries = Remote.entries(call.arg("setting.webhooks"))
        if (entries.isEmpty()) return ActionResult.NeedsSetup(call.connector.id, "Trag zuerst einen Webhook ein (Name=URL).")
        val hook = Remote.pick(entries, call.arg("name")) ?: return ActionResult.Failed("Den Webhook „${call.arg("name")}“ kenne ich nicht. Eingerichtet: ${entries.joinToString { it.name }}.")
        val host = runCatching { Uri.parse(hook.value).host.orEmpty() }.getOrDefault("")
        val local = Remote.isHomeHost(host)
        if (hook.value.startsWith("http://") && !local) return ActionResult.Failed("Unverschlüsseltes http ist nur im Heimnetz erlaubt.")
        return when (val r = http.send("POST", hook.value, body = "{\"source\":\"aether\",\"name\":\"${hook.name.replace("\"", "")}\"}", allowLocalHttp = local)) {
            is NetResult.Ok -> if (r.value.code in 200..299) ActionResult.Done("„${hook.name}“ ausgelöst.") else ActionResult.Failed("Der Webhook antwortet mit Fehler ${r.value.code}.")
            is NetResult.Err -> ActionResult.Failed("Webhook nicht erreichbar: ${r.error.userMessage()}")
        }
    }

    // ───────────── SSH (nur Befehle aus der Liste) ─────────────

    private suspend fun ssh(call: ActionCall): ActionResult {
        val commands = Remote.entries(call.arg("setting.ssh_commands"))
        val hostPort = call.arg("setting.ssh_host").trim()
        val user = call.arg("setting.ssh_user").trim()
        val password = call.arg("setting.ssh_password")
        if (commands.isEmpty() || hostPort.isBlank() || user.isBlank()) {
            return ActionResult.NeedsSetup(call.connector.id, "Für Server-Befehle brauche ich Server, Benutzer, Passwort und die Liste erlaubter Befehle.")
        }
        val cmd = Remote.pick(commands, call.arg("name"))
            ?: return ActionResult.Failed("Der Befehl „${call.arg("name")}“ steht nicht auf der Liste. Erlaubt: ${commands.joinToString { it.name }}.")
        val host = hostPort.substringBefore(':')
        val port = hostPort.substringAfter(':', "22").toIntOrNull() ?: 22
        if (!Remote.isHomeHost(host)) return ActionResult.Failed("SSH ist nur zu Adressen im Heimnetz erlaubt.")
        return sshLock.withLock {
            withContext(Dispatchers.IO) {
                var session: com.jcraft.jsch.Session? = null
                try {
                    val jsch = JSch()
                    // Trust-on-first-use: Schlüssel des Servers beim ersten Mal merken, danach prüfen.
                    val knownHosts = File(context.filesDir, "ssh_known_hosts").apply { if (!exists()) createNewFile() }
                    jsch.setKnownHosts(knownHosts.path)
                    session = jsch.getSession(user, host, port).apply {
                        setPassword(password)
                        setConfig("StrictHostKeyChecking", "accept-new")
                        setConfig("PreferredAuthentications", "password,keyboard-interactive")
                        timeout = 10_000
                        connect(10_000)
                    }
                    val channel = session.openChannel("exec") as ChannelExec
                    channel.setCommand(cmd.value)
                    val out = channel.inputStream
                    channel.connect(8_000)
                    val text = StringBuilder()
                    val buf = ByteArray(4096)
                    val deadline = System.currentTimeMillis() + 30_000
                    while (System.currentTimeMillis() < deadline) {
                        while (out.available() > 0) {
                            val n = out.read(buf)
                            if (n < 0) break
                            if (text.length < 2_000) text.append(String(buf, 0, n, Charsets.UTF_8))
                        }
                        if (channel.isClosed) break
                        Thread.sleep(150)
                    }
                    val exit = channel.exitStatus
                    channel.disconnect()
                    val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }.takeLast(6)
                    if (exit == 0 || exit == -1) ActionResult.Done("„${cmd.name}“ ausgeführt.", lines = lines)
                    else ActionResult.Failed("„${cmd.name}“ endete mit Fehlercode $exit.")
                } catch (e: com.jcraft.jsch.JSchException) {
                    val m = e.message.orEmpty()
                    ActionResult.Failed(
                        when {
                            m.contains("Auth", ignoreCase = true) -> "Anmeldung am Server fehlgeschlagen – Benutzer oder Passwort prüfen."
                            m.contains("HostKey", ignoreCase = true) -> "Der Server-Schlüssel hat sich geändert – aus Sicherheitsgründen abgebrochen."
                            else -> "Server nicht erreichbar: $m"
                        },
                    )
                } catch (e: Exception) {
                    ActionResult.Failed("SSH fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    session?.disconnect()
                }
            }
        }
    }

    // ───────────── Spotify & eigener Stream ─────────────

    private fun playlist(call: ActionCall): ActionResult {
        val id = Spotify.playlistId(call.arg("setting.playlist"))
            ?: return ActionResult.NeedsSetup(call.connector.id, "Hinterlege deine Lieblings-Playlist (Spotify → Teilen → Link kopieren).")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(Spotify.playlistUri(id)))
            .setPackage(Spotify.PACKAGE)
            .putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            ActionResult.Done("Deine Playlist startet in Spotify.")
        } catch (e: ActivityNotFoundException) {
            ActionResult.Failed("Spotify ist nicht installiert.")
        }
    }

    /**
     * „Spiele …“ aus dem Musik-Konnektor: Ist Spotify die bevorzugte App (oder keine gewählt und Spotify installiert),
     * läuft es über Spotify mit Ansage – sonst wie bisher per Such-Intent an die gewählte App.
     */
    private suspend fun playSearch(call: ActionCall): ActionResult {
        val query = call.arg("query").trim()
        val player = call.arg("setting.player").trim()
        if (player == Spotify.PACKAGE || (player.isEmpty() && installed(Spotify.PACKAGE))) return spotifyPlay(query, playlist = false)
        val intent = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(android.app.SearchManager.QUERY, query)
            .putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (player.isNotEmpty()) intent.setPackage(player)
        return try {
            context.startActivity(intent)
            ActionResult.Done("Ich spiele $query.")
        } catch (e: ActivityNotFoundException) {
            ActionResult.Failed("Keine Musik-App gefunden, die das abspielen kann.")
        }
    }

    private fun installed(pkg: String) = runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    /** Laufende Spotify-Sitzung (braucht den Benachrichtigungszugriff von „Läuft gerade“), sonst null. */
    private fun spotifySession(): android.media.session.MediaController? = runCatching {
        val msm = context.getSystemService(android.media.session.MediaSessionManager::class.java)
        msm.getActiveSessions(android.content.ComponentName(context, com.aether.home.media.MediaListenerService::class.java))
            .firstOrNull { it.packageName == Spotify.PACKAGE }
    }.getOrNull()

    /** Was Spotify gerade spielt, zum Ansagen: Playlist-/Mix-Name, sonst „Titel“ von Künstler. */
    private fun spotifyLabel(c: android.media.session.MediaController): String? {
        c.queueTitle?.toString()?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("Warteschlange", ignoreCase = true) && !it.equals("Queue", ignoreCase = true)
        }?.let { return it }
        val m = c.metadata ?: return null
        val title = m.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        if (title.isEmpty()) return null
        val artist = m.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
        return if (artist.isEmpty()) "„$title“" else "„$title“ von $artist"
    }

    /**
     * Spotify wie bei einem Sprachassistenten: „Spiele Queen“, „Spiele die Playlist Chill“ oder nur „Spotify“
     * (= das zuletzt Gehörte fortsetzen und ansagen). Läuft Spotify schon, wird über die Mediensitzung gesteuert
     * und Aether bleibt im Vordergrund; sonst startet Spotify per Such-Intent.
     */
    private suspend fun spotifyPlay(query: String, playlist: Boolean): ActionResult {
        if (!installed(Spotify.PACKAGE)) return ActionResult.Failed("Spotify ist nicht installiert.")
        val q = query.trim().trimEnd('.', '!', '?')
        if (q.isNotEmpty() && !guestMode() && privateSpotify.connected) {
            return privateSpotify.play(q, playlist)
        }
        val extras = android.os.Bundle().apply {
            if (q.isNotEmpty()) {
                putString(android.app.SearchManager.QUERY, q)
                if (playlist) {
                    putString(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/playlist")
                    putString("android.intent.extra.playlist", q)
                } else {
                    putString(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                }
            }
        }
        val session = spotifySession()
        if (session != null) {
            if (q.isEmpty()) session.transportControls.play() else session.transportControls.playFromSearch(q, extras)
        } else {
            val intent = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .setPackage(Spotify.PACKAGE)
                .putExtras(extras)
                .putExtra(android.app.SearchManager.QUERY, q)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                return ActionResult.Failed("Spotify ließ sich nicht starten.")
            }
        }
        val playing = withTimeoutOrNull(5_000) {
            var match: android.media.session.MediaController? = null
            while (match == null) {
                val current = spotifySession()
                if (current?.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING &&
                    (q.isEmpty() || spotifyMatches(current, q, playlist))) {
                    match = current
                } else {
                    kotlinx.coroutines.delay(400)
                }
            }
            match
        } ?: return ActionResult.Failed(
            if (q.isEmpty()) "Spotify hat das Fortsetzen nicht bestätigt."
            else "Spotify hat die Wiedergabe für „$q“ nicht bestätigt."
        )
        val label = spotifyLabel(playing)
        return ActionResult.Done(label?.let { "Okay, $it auf Spotify." } ?: "Okay, Spotify läuft.")
    }

    private fun spotifyMatches(controller: android.media.session.MediaController, query: String, playlist: Boolean): Boolean {
        val fields = mutableListOf(controller.queueTitle?.toString())
        if (!playlist) {
            val metadata = controller.metadata
            fields += metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
            fields += metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
            fields += metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM)
        }
        return fields.filterNotNull().any { it.contains(query, ignoreCase = true) }
    }

    private suspend fun stream(call: ActionCall): ActionResult {
        val url = call.arg("setting.stream_url").trim()
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return ActionResult.NeedsSetup(call.connector.id, "Trag die Adresse deines Webradio-Streams ein.")
        }
        if (!connectivity.currentlyOnline()) return ActionResult.Failed("Fürs Webradio brauche ich Internet.")
        val name = call.arg("setting.stream_name").ifBlank { "Mein Radio" }
        radio.play(RadioStation(id = "custom-${url.hashCode()}", name = name, url = url))
        return ActionResult.Done("Hier ist $name.")
    }

    // ───────────── Übersetzer ─────────────

    private suspend fun translate(call: ActionCall): ActionResult {
        val text = Translate.cleanText(call.arg("text"))
        if (text.isBlank()) return ActionResult.Failed("Was soll ich übersetzen?")
        val spoken = Translate.language(call.arg("lang"))
        val toGerman = call.arg("to") == "de"
        val target: Language = if (toGerman) Translate.languages.first { it.code == "de" }
        else spoken ?: Translate.languages.firstOrNull { it.code == call.arg("setting.default_target") } ?: Translate.languages.first { it.code == "en" }
        val source: Language? = if (toGerman) spoken else Translate.languages.first { it.code == "de" }

        // 1. Cloud-KI (natürlichere Übersetzung), solange die Cloud erlaubt ist.
        if (cloud.cloudAllowed()) {
            cloud.complete(listOf(CloudMessage("user", Translate.instruction(text, source, target))), maxTokens = 200, timeoutMs = 8_000)
                ?.let { t -> return done(text, Translate.cleanText(t), target, "Cloud-KI") }
        }
        // 2. Offline mit ML Kit.
        val mode = call.arg("setting.offline_models").ifBlank { "wifi" }
        if (mode == "never") return ActionResult.Failed("Ohne Internet kann ich gerade nicht übersetzen (Offline-Sprachpakete sind ausgeschaltet).")
        val src = mlCode(source?.code ?: "de") ?: return ActionResult.Failed("Diese Sprache kann ich offline nicht übersetzen.")
        val dst = mlCode(target.code) ?: return ActionResult.Failed("Diese Sprache kann ich offline nicht übersetzen.")
        return translateLock.withLock {
            val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
            try {
                val conditions = if (mode == "any") DownloadConditions.Builder().build() else DownloadConditions.Builder().requireWifi().build()
                val ready = withTimeoutOrNull(120_000) { await(translator.downloadModelIfNeeded(conditions)) != null } == true
                if (!ready) return@withLock ActionResult.Failed(
                    if (connectivity.currentlyOnline()) "Das Sprachpaket für ${target.name} wird geladen – das geht nur im WLAN (Einstellung „Sprachpakete“)."
                    else "Für ${target.name} fehlt noch das Offline-Sprachpaket. Es wird beim nächsten WLAN geladen.",
                )
                val result = (await(translator.translate(text)) as? String) ?: return@withLock ActionResult.Failed("Die Übersetzung hat nicht geklappt.")
                done(text, result, target, "offline (ML Kit)")
            } finally {
                translator.close()
            }
        }
    }

    private fun done(original: String, translated: String, target: Language, via: String) = ActionResult.Done(
        "Auf ${target.name}: $translated",
        card = AnswerCard.of(CardKind.INFO, "Übersetzung · ${target.name}", translated, listOf("„$original“", "Übersetzt $via")),
    )

    private fun mlCode(code: String): String? = when (code) {
        "de" -> TranslateLanguage.GERMAN
        "en" -> TranslateLanguage.ENGLISH
        "pl" -> TranslateLanguage.POLISH
        "ru" -> TranslateLanguage.RUSSIAN
        "uk" -> TranslateLanguage.UKRAINIAN
        "fr" -> TranslateLanguage.FRENCH
        "es" -> TranslateLanguage.SPANISH
        "it" -> TranslateLanguage.ITALIAN
        "tr" -> TranslateLanguage.TURKISH
        "nl" -> TranslateLanguage.DUTCH
        else -> null
    }

    /** Task-Ergebnis; für Task<Void> (Download) liefert Erfolg Unit statt null. */
    private suspend fun <T> await(task: Task<T>): Any? = suspendCancellableCoroutine { cont ->
        task.addOnSuccessListener { if (cont.isActive) cont.resume(it ?: Unit) }
            .addOnFailureListener { Log.w(TAG, "ML Kit: ${it.message}"); if (cont.isActive) cont.resume(null) }
            .addOnCanceledListener { if (cont.isActive) cont.resume(null) }
    }
}
