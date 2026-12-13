package com.aether.home.studio

import android.content.Context
import android.util.AtomicFile
import com.aether.home.di.AppContainer
import com.aether.home.core.routines.Routine
import com.aether.home.core.routines.SystemStep
import com.aether.home.core.connectors.ManifestParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File

@Serializable
data class StudioWidget(
    val id: String, val kind: String = "text", val text: String = "Aether",
    val x: Float = 5f, val y: Float = 10f, val width: Float = 35f, val height: Float = 20f,
    val size: Int = 28, val color: String = "#ffffff", val radius: Int = 20,
    val background: String = "#202536", val action: String = "",
)
@Serializable
data class StudioTheme(
    val name: String = "Mein Dashboard", val background: String = "#101420",
    val accent: String = "#65ddd3", val motion: Boolean = true,
    val backgroundType: String = "gradient", val colors: List<String> = listOf("#101420", "#25443e"),
    val angle: Int = 135, val screensaver: Boolean = false,
    val media: String = "", val widgets: List<StudioWidget> = emptyList(),
)

class StudioRepository(context: Context) {
    val directory = File(context.noBackupFilesDir, "studio").apply { mkdirs() }
    private val saved = AtomicFile(File(directory, "theme.json"))
    private val _theme = MutableStateFlow(runCatching {
        codec.decodeFromString(StudioTheme.serializer(), saved.readFully().decodeToString())
    }.getOrNull())
    val theme = _theme.asStateFlow()
    val workspace = StudioWorkspace(this)
    @Volatile private var previewUntil = 0L
    @Synchronized fun apply(theme: StudioTheme, temporary: Boolean) {
        validate(theme)
        if (!temporary) write(saved, codec.encodeToString(StudioTheme.serializer(), theme).encodeToByteArray())
        _theme.value = theme
        previewUntil = if (temporary) android.os.SystemClock.elapsedRealtime() + 60_000 else 0
    }
    @Synchronized fun restore() {
        previewUntil = 0
        _theme.value = runCatching { codec.decodeFromString(StudioTheme.serializer(), saved.readFully().decodeToString()) }.getOrNull()
    }
    @Synchronized fun reset() { saved.delete(); restore() }
    @Synchronized fun expire() {
        if (previewUntil != 0L && android.os.SystemClock.elapsedRealtime() >= previewUntil) restore()
    }
    fun media(name: String): File {
        require(name.matches(Regex("""[a-f0-9]{64}\.(jpg|png|mp4)""")))
        return File(directory, name)
    }
    fun asset(name: String, bytes: ByteArray) {
        require(bytes.size in 1..12 * 1024 * 1024)
        write(AtomicFile(media(name)), bytes)
    }
    companion object {
        val codec = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        private val color = Regex("#[a-fA-F0-9]{6}")
        fun validate(theme: StudioTheme) {
            require(theme.name.length in 1..80 && color.matches(theme.background) && color.matches(theme.accent))
            require(theme.backgroundType in setOf("solid", "gradient", "image", "video"))
            require(theme.colors.size in 2..6 && theme.colors.all { color.matches(it) } && theme.angle in 0..360)
            require(theme.widgets.size <= 24 && theme.widgets.map { it.id }.distinct().size == theme.widgets.size)
            require(theme.media.isEmpty() || theme.media.matches(Regex("""[a-f0-9]{64}\.(jpg|png|mp4)""")))
            theme.widgets.forEach { w ->
                require(w.kind in setOf("clock", "date", "text", "weather", "music", "button", "timers", "shopping"))
                require(w.x.isFinite() && w.y.isFinite() && w.width.isFinite() && w.height.isFinite())
                require(w.x in 0f..95f && w.y in 0f..95f && w.width in 5f..100f && w.height in 5f..100f)
                require(w.x + w.width <= 100.1f && w.y + w.height <= 100.1f)
                require(w.size in 12..100 && w.radius in 0..80 && color.matches(w.color) && color.matches(w.background))
                require(w.text.length <= 240 && w.action.length <= 240 && w.id.length in 1..80)
            }
        }
        fun write(file: AtomicFile, bytes: ByteArray) {
            val stream = file.startWrite()
            try { stream.write(bytes); file.finishWrite(stream) }
            catch (e: Exception) { file.failWrite(stream); throw e }
        }
    }
}

object StudioApi {
    suspend fun handle(c: AppContainer, path: String, body: ByteArray, query: Map<String, String>): String = withContext(Dispatchers.IO) {
        try {
            val json = StudioRepository.codec
            val obj = if (body.isEmpty() || path == "/v1/studio-asset") JsonObject(emptyMap())
                else json.parseToJsonElement(body.decodeToString()).jsonObject
            when (path) {
                "/v1/studio" -> {
                    buildJsonObject {
                        put("version", 1)
                        put("theme", c.studio.theme.value?.let { json.encodeToJsonElement(StudioTheme.serializer(), it) } ?: JsonNull)
                        put("routines", JsonArray(c.routines.routines.value.map { json.encodeToJsonElement(Routine.serializer(), it) }))
                        put("skills", JsonArray(c.connectors.installed.value.map { connector ->
                            val manifest = json.parseToJsonElement(ManifestParser.encodeManifest(connector.manifest)).jsonObject
                            JsonObject(manifest + ("currentValues" to buildJsonObject {
                                connector.manifest.settings.filter { it.type != com.aether.home.core.connectors.SettingType.SECRET }.forEach {
                                    put(it.key, connector.setting(it.key))
                                }
                            }))
                        }))
                        val settings = c.settings.current()
                        put("configuration", buildJsonObject {
                            put("saverDelay", settings.screensaverDelayMin)
                            put("speechRate", settings.speechRate)
                            put("speechPitch", settings.speechPitch)
                            put("conversation", settings.conversationMode)
                            put("context", settings.useContext)
                            put("autostart", settings.autostartOnBoot)
                            put("wakeEnabled", settings.wakeWordEnabled)
                            put("backgroundListening", settings.wakeWordBackground)
                            put("bargeIn", settings.bargeInByVoice)
                            put("briefing", settings.briefingEnabled)
                            put("userName", settings.userName)
                            put("language", settings.recognitionLanguage)
                            put("updateMode", settings.appUpdateMode.name)
                        })
                        put("studioVersion", 1)
                        put("builtins", JsonArray(com.aether.home.connectors.Builtins.SUPPORTED.sorted().map { JsonPrimitive(it) }))
                    }.toString()
                }
                "/v1/studio-workspace" -> json.encodeToString(StudioWorkspaceState.serializer(), c.studio.workspace.read())
                "/v1/studio-focus" -> buildJsonObject { put("remainingMs", c.focus.remainingMs()) }.toString()
                "/v1/studio-room" -> {
                    c.studio.workspace.assign(json.decodeFromJsonElement(RoomAssignment.serializer(), obj))
                    """{"ok":true}"""
                }
                "/v1/studio-board" -> {
                    val id = obj["remove"]?.jsonPrimitive?.content
                    if (id != null) c.studio.workspace.removeSchedule(id)
                    else c.studio.workspace.schedule(json.decodeFromJsonElement(ScheduledBoard.serializer(), obj))
                    """{"ok":true}"""
                }
                "/v1/studio-job" -> {
                    val job = json.decodeFromJsonElement(StudioJob.serializer(), obj.getValue("job"))
                    val operation = obj.getValue("operation").jsonPrimitive.content
                    if (operation == "delete") {
                        c.studio.workspace.removeJob(job.id, job.revision)
                        """{"ok":true}"""
                    } else {
                        val updated = c.studio.workspace.update(job, operation)
                        if (operation == "present") withContext(Dispatchers.Main) {
                            c.presence.onUserActivity()
                            c.idle.onUserActivity()
                            c.bridge.emit(com.aether.home.system.UiEvent.GO_HOME)
                        }
                        json.encodeToString(StudioJob.serializer(), updated)
                    }
                }
                "/v1/studio-draft" -> createDraft(c, obj.getValue("prompt").jsonPrimitive.content)
                "/v1/studio-files" -> {
                    JsonArray(c.link.inbox.value.filter { it.kind == com.aether.home.core.sync.DropKind.FILE }.map { item ->
                        buildJsonObject {
                            put("id", item.id); put("name", item.fileName); put("mime", item.mime); put("size", item.size)
                        }
                    }).toString()
                }
                "/v1/studio-file" -> {
                    val id = obj.getValue("id").jsonPrimitive.content
                    val item = c.link.inbox.value.firstOrNull { it.id == id } ?: error("Datei fehlt")
                    val file = c.link.fileOf(item) ?: error("Datei fehlt")
                    require(file.length() <= 12 * 1024 * 1024) { "Datei ist größer als 12 MB" }
                    buildJsonObject {
                        put("name", item.fileName)
                        put("mime", item.mime)
                        put("data", android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP))
                    }.toString()
                }
                "/v1/studio-settings" -> {
                    obj.forEach { (key, value) ->
                        val text = value.jsonPrimitive.content
                        when (key) {
                            "saverDelay" -> c.settings.setScreensaverDelay(text.toInt().coerceIn(0, 120))
                            "speechRate" -> c.settings.setSpeechRate(text.toFloat().coerceIn(0.5f, 2f))
                            "speechPitch" -> c.settings.setSpeechPitch(text.toFloat().coerceIn(0.5f, 2f))
                            "conversation" -> c.settings.setConversationMode(text.toBooleanStrict())
                            "context" -> c.settings.setUseContext(text.toBooleanStrict())
                            "autostart" -> c.settings.setAutostartOnBoot(text.toBooleanStrict())
                            "wakeEnabled" -> c.settings.setWakeWordEnabled(text.toBooleanStrict())
                            "backgroundListening" -> c.settings.setWakeWordBackground(text.toBooleanStrict())
                            "bargeIn" -> c.settings.setBargeInByVoice(text.toBooleanStrict())
                            "briefing" -> c.settings.setBriefingEnabled(text.toBooleanStrict())
                            "userName" -> c.settings.setUserName(text)
                            "language" -> {
                                require(text in setOf("de-DE", "de-AT", "de-CH", "en-US"))
                                c.settings.setRecognitionLanguage(text)
                            }
                            "brightness" -> require(c.systemAccess.setBrightness(text.toInt().coerceIn(1, 100))) { "Android-Freigabe zum Ändern der Helligkeit fehlt" }
                            "updateMode" -> c.settings.setAppUpdateMode(com.aether.home.core.settings.UpdateMode.valueOf(text))
                            else -> error("Unbekannte Einstellung")
                        }
                    }
                    """{"ok":true}"""
                }
                "/v1/studio-skill-settings" -> {
                    val id = obj.getValue("id").jsonPrimitive.content
                    val connector = c.connectors.get(id) ?: error("Skill fehlt")
                    val values = obj.getValue("values").jsonObject
                    values.forEach { (key, value) ->
                        require(connector.manifest.settings.any { it.key == key }) { "Unbekannte Skill-Einstellung" }
                        c.connectors.setSetting(id, key, value.jsonPrimitive.content)
                    }
                    """{"ok":true}"""
                }
                "/v1/studio-theme" -> {
                    val operation = obj["operation"]?.jsonPrimitive?.content ?: "preview"
                    when (operation) {
                        "restore" -> c.studio.restore()
                        "reset" -> c.studio.reset()
                        "preview", "save" -> c.studio.apply(json.decodeFromJsonElement(StudioTheme.serializer(), obj.getValue("theme")), operation == "preview")
                        else -> error("Unbekannte Theme-Aktion")
                    }
                    """{"ok":true}"""
                }
                "/v1/studio-asset" -> {
                    c.studio.asset(query["name"] ?: error("Dateiname fehlt"), body)
                    """{"ok":true}"""
                }
                "/v1/studio-routine" -> {
                    val operation = obj["operation"]?.jsonPrimitive?.content ?: "save"
                    if (operation == "delete") c.routines.delete(obj.getValue("id").jsonPrimitive.content)
                    else {
                        val routine = json.decodeFromJsonElement(Routine.serializer(), obj.getValue("routine"))
                        require(routine.id.matches(Regex("[a-zA-Z0-9_-]{1,60}")) && routine.name.length in 1..80)
                        require(routine.triggers.size in 1..12 && routine.triggers.all { it.length in 1..120 })
                        require(routine.steps.size in 1..20 && routine.steps.all {
                            (it.type == "command" && it.value.length in 1..240) || (it.type == "system" && SystemStep.of(it.value) != null)
                        })
                        c.routines.save(routine.copy(builtin = c.routines.routines.value.any { it.id == routine.id && it.builtin }))
                    }
                    """{"ok":true}"""
                }
                "/v1/studio-skill" -> {
                    val manifest = obj["manifest"] ?: error("Manifest fehlt")
                    c.connectors.installStudioManifest(manifest.toString())
                    """{"ok":true}"""
                }
                else -> error("Studio-Endpunkt unbekannt")
            }
        } catch (e: Exception) {
            buildJsonObject { put("error", e.message ?: "Studio-Änderung fehlgeschlagen") }.toString()
        }
    }
    private suspend fun createDraft(c: AppContainer, prompt: String): String {
        require(prompt.isNotBlank() && prompt.length <= 500)
        require(c.cloud.cloudAllowed() && !c.guestMode && !c.presence.privacy) { "Für KI-Entwürfe muss Cloud-KI auf Home freigegeben sein." }
        val system = """
            Erstelle einen deutschen Entwurf für ein Dashboard und eine Sprachroutine.
            Antworte nur als JSON-Objekt mit name (String), trigger (String),
            widgets (Liste mit maximal vier Objekten kind und text; kind ist clock, date, weather, music oder text),
            commands (Liste von maximal sechs kurzen Aether-Sprachbefehlen),
            sowie optional schedule (Objekt mit hour, minute und days als Wochentage von 1 bis 7).
            Der Entwurf wird vor der Aktivierung vom Benutzer geprüft.
        """.trimIndent()
        val messages = listOf(
            com.aether.home.core.cloud.CloudMessage("system", system),
            com.aether.home.core.cloud.CloudMessage("user", prompt),
        )
        val answer = c.cloud.complete(messages, maxTokens = 700, timeoutMs = 20_000) ?: error("KI hat keinen Entwurf geliefert.")
        val payload = answer.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return StudioRepository.codec.parseToJsonElement(payload).jsonObject.toString()
    }

}
