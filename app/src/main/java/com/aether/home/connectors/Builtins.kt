package com.aether.home.connectors

import android.Manifest
import android.net.Uri
import com.aether.home.core.connectors.GermanDateTime
import com.aether.home.core.settings.DetailLevel
import com.aether.home.core.vision.VisionMode
import com.aether.home.core.vision.VisionRequests
import com.aether.home.core.vision.VisionSource
import com.aether.home.data.content.Weather
import com.aether.home.data.content.WeatherCodes
import com.aether.home.data.content.WeatherRepository
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import com.aether.home.media.ImageIndex
import com.aether.home.presence.PresenceController
import com.aether.home.system.AppLauncher
import com.aether.home.system.LaunchMode
import com.aether.home.system.LaunchOutcome
import com.aether.home.system.SystemStatusMonitor
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Eingebaute Fähigkeiten, die Manifeste über `"handler": {"type": "builtin", "builtin": "<name>"}` nutzen.
 * Neue Konnektor-Versionen dürfen diese beliebig kombinieren (eigene Texte, Befehle, Argumente) –
 * nur eine NEUE Fähigkeit hier erfordert ein App-Update.
 */
class Builtins(
    private val weather: WeatherRepository,
    private val calendar: CalendarAccess,
    private val media: MediaControl,
    private val email: EmailComposer,
    private val images: ImageIndex,
    private val launcher: AppLauncher,
    private val presence: () -> PresenceController,
    private val connectors: () -> ConnectorRepository,
    private val systemStatus: SystemStatusMonitor,
    private val camera: com.aether.home.media.CameraSnapshot,
    private val deviceMode: () -> com.aether.home.core.ai.DeviceMode?,
) {
    /** Fähigkeiten seit 0.7 (Dateiversand, System, Listen, Monitor, ÖPNV, Aether Fast Drop) – vom AppContainer gesetzt. */
    @Volatile var extra: ExtraBuiltins? = null

    /** Seit 0.8: Bildanalyse (Cloud-Vision / ML Kit) und Bildgenerator – vom AppContainer gesetzt. */
    @Volatile var vision: com.aether.home.media.VisionService? = null
    @Volatile var imageGen: ImageGenBuiltins? = null
    @Volatile var tools: ToolsBuiltins? = null
    @Volatile var home: HomeBuiltins? = null
    /** Seit 0.9.40: WebUntis und Musikerkennung – vom AppContainer gesetzt. */
    @Volatile var skills: SkillBuiltins? = null

    /** Liefert das „aktuelle“ Bild (zuletzt erzeugt/geteilt/empfangen oder neuestes Foto). */
    @Volatile var latestImage: (suspend () -> android.graphics.Bitmap?)? = null

    companion object {
        val SUPPORTED = setOf(
            "weather.current", "weather.forecast", "weather.place",
            "email.compose",
            "calendar.upcoming", "calendar.create",
            "media.key", "media.volume",
            "images.search", "images.index",
            "apps.launch", "apps.return_home",
            "presence.set", "presence.sleep",
            "camera.describe", "camera.read", "camera.photo",
        ) + ExtraBuiltins.SUPPORTED + ImageGenBuiltins.SUPPORTED + ToolsBuiltins.SUPPORTED + HomeBuiltins.SUPPORTED + SkillBuiltins.SUPPORTED
        private val DAY = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.GERMAN)
    }

    suspend fun run(name: String, call: ActionCall): ActionResult = when (name) {
        "weather.current" -> weatherCurrent(call)
        "weather.forecast" -> weatherForecast(call)
        "weather.place" -> weatherPlace(call)
        "email.compose" -> emailCompose(call)
        "calendar.upcoming" -> calendarUpcoming(call)
        "calendar.create" -> calendar.create(call.arg("text"))
            ?.let { ActionResult.Done("Ich habe den Termin $it vorbereitet – bitte in der Kalender-App speichern.") }
            ?: ActionResult.Failed("Keine Kalender-App gefunden.")
        "media.key" -> if (media.key(call.arg("key"))) ActionResult.Done(
            when (call.arg("key")) { "next" -> "Nächster Titel."; "previous" -> "Vorheriger Titel."; else -> if (media.isMusicActive()) "Pausiert." else "Wiedergabe läuft." },
        ) else ActionResult.Failed("Unbekannte Medientaste.")
        "media.volume" -> {
            val direction = call.arg("direction")
            if (media.volume(direction)) ActionResult.Done(if (direction == "down") "Leiser." else "Lauter.")
            else ActionResult.Failed("Die Medienlautstärke lässt sich gerade nicht ändern.")
        }
        "images.search" -> imageSearch(call)
        "images.index" -> imageIndex(call)
        "apps.launch" -> appLaunch(call)
        "apps.return_home" -> { launcher.returnToDashboard(); ActionResult.Done("Zurück zum Dashboard.") }
        "presence.set" -> presenceSet(call)
        "presence.sleep" -> { presence().sleepNow(); ActionResult.Done("Gute Nacht – ich gehe in den Ruhemodus.") }
        "camera.describe" -> if (vision != null) cameraVision(call, VisionMode.DESCRIBE) else cameraDescribe(call)
        "camera.read" -> if (vision != null) cameraVision(call, VisionMode.READ) else cameraRead(call)
        "camera.photo" -> cameraPhoto(call)
        else -> extra?.run(name, call) ?: imageGen?.run(name, call) ?: tools?.run(name, call) ?: home?.run(name, call) ?: skills?.run(name, call) ?: ActionResult.Failed("Die Fähigkeit „$name“ benötigt ein App-Update.")
    }

    /** Foto für „Mach ein Foto und schick es an …“ (Kamera kurz von der Anwesenheitserkennung ausleihen). */
    suspend fun snapshotForSharing(front: Boolean): android.graphics.Bitmap? =
        if (!hasCamera()) null else presence().withCameraReleased { camera.capture(front) }

    // ───────────── Wetter ─────────────

    private suspend fun currentWeather(): Weather? {
        weather.refresh(maxAgeMs = 10 * 60_000L)
        return weather.state.value.data
    }

    private fun describeNow(w: Weather, detail: DetailLevel): String {
        val look = WeatherCodes.describe(w.code)
        val t = w.temperatureC.roundToInt()
        val today = w.daily.firstOrNull()
        return when (detail) {
            DetailLevel.BRIEF -> "$t Grad, ${look.text.lowercase()}."
            DetailLevel.BALANCED -> "In ${w.place} sind es $t Grad, ${look.text.lowercase()}." +
                (today?.let { " Heute ${it.minC.roundToInt()} bis ${it.maxC.roundToInt()} Grad." } ?: "")
            DetailLevel.DETAILED, DetailLevel.TECHNICAL -> buildString {
                append("In ${w.place} sind es $t Grad, gefühlt ${w.apparentC.roundToInt()}, ${look.text.lowercase()}.")
                today?.let { append(" Heute ${it.minC.roundToInt()} bis ${it.maxC.roundToInt()} Grad, Sonnenuntergang ${it.sunset} Uhr.") }
                append(" Wind ${w.windKmh.roundToInt()} km/h")
                if (w.humidity >= 0) append(", Luftfeuchte ${w.humidity} %")
                append('.')
                if (detail == DetailLevel.TECHNICAL) append(" Quelle: Open-Meteo, WMO-Code ${w.code}.")
            }
        }
    }

    private fun describeDay(w: Weather, date: LocalDate, detail: DetailLevel): String? {
        val d = w.daily.firstOrNull { it.date == date } ?: return null
        val label = when (date) {
            LocalDate.now() -> "Heute"
            LocalDate.now().plusDays(1) -> "Morgen"
            else -> date.format(DAY).replaceFirstChar { it.uppercase() }
        }
        val look = WeatherCodes.describe(d.code)
        return when (detail) {
            DetailLevel.BRIEF -> "$label ${d.maxC.roundToInt()} Grad, ${look.text.lowercase()}."
            else -> "$label in ${w.place}: ${look.text}, ${d.minC.roundToInt()} bis ${d.maxC.roundToInt()} Grad." +
                if (detail >= DetailLevel.DETAILED) " Sonne von ${d.sunrise} bis ${d.sunset} Uhr." else ""
        }
    }

    private suspend fun weatherCurrent(call: ActionCall): ActionResult {
        val w = currentWeather() ?: return ActionResult.Failed(weather.state.value.error?.userMessage() ?: "Keine Wetterdaten verfügbar.")
        val lines = if (call.detail >= DetailLevel.DETAILED) w.daily.drop(1).take(3).mapNotNull { describeDay(w, it.date, DetailLevel.BRIEF) } else emptyList()
        return ActionResult.Done(describeNow(w, call.detail), lines = lines)
    }

    private suspend fun weatherForecast(call: ActionCall): ActionResult {
        val w = currentWeather() ?: return ActionResult.Failed(weather.state.value.error?.userMessage() ?: "Keine Wetterdaten verfügbar.")
        val whenText = call.arg("when")
        val date = GermanDateTime.parse(whenText, LocalDateTime.now())?.dateTime?.toLocalDate()
        if (date == null) {
            val week = w.daily.take(if (call.detail == DetailLevel.BRIEF) 3 else 7).mapNotNull { describeDay(w, it.date, DetailLevel.BRIEF) }
            return ActionResult.Done("Die Aussichten für ${w.place}:", lines = week)
        }
        return describeDay(w, date, call.detail)?.let { ActionResult.Done(it) }
            ?: ActionResult.Failed("Für ${date.format(DAY)} habe ich noch keine Vorhersage (maximal 7 Tage).")
    }

    private suspend fun weatherPlace(call: ActionCall): ActionResult {
        val name = GermanDateTime.stripDateWords(call.arg("place")).ifBlank { call.arg("place") }
        val place = when (val g = weather.geocode(name)) {
            is NetResult.Err -> return ActionResult.Failed("Ortssuche nicht möglich: ${g.error.userMessage()}")
            is NetResult.Ok -> g.value ?: return ActionResult.Failed("Ich kenne keinen Ort „$name“.")
        }
        return when (val r = weather.fetchFor(place)) {
            is NetResult.Err -> ActionResult.Failed("Wetter für ${place.name} nicht abrufbar: ${r.error.userMessage()}")
            is NetResult.Ok -> {
                val date = GermanDateTime.parse(call.arg("place"), LocalDateTime.now())?.dateTime?.toLocalDate()
                val text = date?.takeIf { it != LocalDate.now() }?.let { describeDay(r.value, it, call.detail) } ?: describeNow(r.value, call.detail)
                ActionResult.Done(text)
            }
        }
    }

    // ───────────── E-Mail ─────────────

    private suspend fun emailCompose(call: ActionCall): ActionResult {
        val attachments = mutableListOf<Uri>()
        call.arg("attachments").lines().map { it.trim() }.filter { it.startsWith("content://") }.forEach { attachments += Uri.parse(it) }
        val query = call.arg("image_query")
        if (query.isNotBlank()) {
            if (!images.hasPermission()) return ActionResult.NeedsPermission(images.permissionToRequest(), "Um passende Fotos anzuhängen, brauche ich Zugriff auf deine Bilder.")
            val max = call.arg("max_images").toIntOrNull()?.coerceIn(1, 20) ?: 5
            val hits = images.search(query, max)
            if (hits.isEmpty()) return ActionResult.Failed("Ich habe keine Fotos zu „$query“ gefunden." + imageHint(query))
            attachments += hits.map { it.uri }
        }
        val signature = call.arg("setting.signature")
        val body = listOf(call.arg("text"), signature).filter { it.isNotBlank() }.joinToString("\n\n")
        val to = call.arg("to").ifBlank { call.arg("setting.default_to") }
        val subject = call.arg("subject").ifBlank { if (query.isNotBlank()) "Fotos: $query" else "" }
        return if (email.compose(to, subject, body, attachments)) {
            ActionResult.Done(
                call.action.response ?: "Die E-Mail ist vorbereitet.",
                lines = if (attachments.isNotEmpty()) listOf("${attachments.size} Anhang/Anhänge") else emptyList(),
            )
        } else ActionResult.Failed("Keine E-Mail-App gefunden.")
    }

    // ───────────── Kalender ─────────────

    private suspend fun calendarUpcoming(call: ActionCall): ActionResult {
        if (!calendar.hasPermission()) return ActionResult.NeedsPermission(Manifest.permission.READ_CALENDAR, "Damit ich deine Termine vorlesen kann, brauche ich Zugriff auf den Kalender.")
        val days = call.arg("days").toIntOrNull()?.coerceIn(1, 31) ?: 1
        val events = calendar.upcoming(days)
        if (events.isEmpty()) return ActionResult.Done(if (days <= 1) "Heute stehen keine Termine mehr an." else "In den nächsten $days Tagen sind keine Termine eingetragen.")
        val lines = events.map { e ->
            val time = if (e.allDay) "ganztägig" else e.begin.format(TIME) + " Uhr"
            val day = if (days <= 1) "" else e.begin.format(DateTimeFormatter.ofPattern("EE d.M.", Locale.GERMAN)) + " "
            val where = if (call.detail >= DetailLevel.DETAILED && e.location.isNotBlank()) " – ${e.location}" else ""
            "$day$time: ${e.title}$where"
        }
        val head = when (events.size) { 1 -> "Ein Termin:"; else -> "${events.size} Termine:" }
        return ActionResult.Done(if (call.detail == DetailLevel.BRIEF) "$head ${lines.first()}" else head, lines = if (call.detail == DetailLevel.BRIEF) emptyList() else lines)
    }

    // ───────────── Bilder ─────────────

    private fun imageHint(query: String): String =
        if (!images.modelInstalled) " Tipp: Im Store bei „Lokale Bildersuche“ die Motiv-Analyse starten, dann finde ich auch Motive wie „$query“." else ""

    private suspend fun imageSearch(call: ActionCall): ActionResult {
        if (!images.hasPermission()) return ActionResult.NeedsPermission(images.permissionToRequest(), "Für die Bildersuche brauche ich Zugriff auf deine Fotos. Sie bleiben auf dem Gerät.")
        val q = call.arg("query")
        val hits = images.search(q, 30)
        if (hits.isEmpty()) return ActionResult.Done("Keine Fotos zu „$q“ gefunden." + imageHint(q))
        return ActionResult.Done("${hits.size} Fotos zu „$q“ gefunden.", images = hits)
    }

    private fun imageIndex(call: ActionCall): ActionResult {
        if (!images.hasPermission()) return ActionResult.NeedsPermission(images.permissionToRequest(), "Für die Motiv-Analyse brauche ich Zugriff auf deine Fotos. Sie bleiben auf dem Gerät.")
        val onlyCharging = call.arg("setting.only_charging") != "false"
        val max = call.arg("setting.max_images").toIntOrNull()?.coerceIn(100, 50_000) ?: 3000
        images.startIndexing(call.arg("model_url"), max, threads = 2) { onlyCharging && !systemStatus.status.value.charging }
        return ActionResult.Done(
            "Motiv-Analyse gestartet. Sie läuft komplett auf dem Gerät" + if (onlyCharging) ", nur während das Gerät lädt." else ".",
        )
    }

    // ───────────── Apps & Anwesenheit ─────────────

    private suspend fun appLaunch(call: ActionCall): ActionResult {
        val pkgArg = call.arg("package")
        val target = if (pkgArg.isNotBlank()) {
            pkgArg
        } else {
            val q = call.arg("app")
            launcher.find(q)?.packageName ?: return ActionResult.Failed("Ich finde keine App „$q“.")
        }
        val appsConnector = connectors().get("aether.apps")
        val modeId = call.arg("mode").ifBlank { appsConnector?.setting("launch_mode").orEmpty() }
        return when (val r = launcher.launch(target, LaunchMode.of(modeId))) {
            is LaunchOutcome.Started -> ActionResult.Done(
                buildString {
                    append("${r.app.label} startet")
                    append(when (r.mode) { LaunchMode.FLOATING -> " im Fenster."; LaunchMode.PIP_DASHBOARD -> " – das Dashboard bleibt als Mini-Fenster sichtbar."; LaunchMode.FULLSCREEN -> "." })
                    r.note?.let { append(" $it") }
                },
            )
            is LaunchOutcome.NotFound -> ActionResult.Failed("Die App ist nicht installiert.")
            is LaunchOutcome.Failed -> ActionResult.Failed("Start fehlgeschlagen: ${r.reason}")
        }
    }

    private suspend fun presenceSet(call: ActionCall): ActionResult {
        val enable = call.arg("enabled") == "true"
        if (enable && !presence().hasCameraPermission()) {
            return ActionResult.NeedsPermission(Manifest.permission.CAMERA, "Für die Anwesenheitserkennung brauche ich die Kamera. Es werden keine Bilder gespeichert oder gesendet.")
        }
        connectors().setSetting("aether.apps", "presence_enabled", enable.toString())
        return ActionResult.Done(if (enable) "Anwesenheitserkennung ist an. Ist länger niemand im Raum, gehe ich in den Ruhemodus." else "Anwesenheitserkennung ist aus.")
    }

    // ───────────── Kamera („Was siehst du?“) ─────────────

    private val cameraPermissionText = "Dafür brauche ich die Kamera. Bilder werden nur auf dem Gerät ausgewertet und nicht gespeichert."

    private fun hasCamera() = presence().hasCameraPermission()

    /** Frontkamera ist immer die Hauptkamera (auch mobil); die Rückkamera nur, wenn sie ausdrücklich eingestellt ist. */
    private fun useFront(call: ActionCall): Boolean = call.arg("setting.camera") != "back"

    private suspend fun snap(call: ActionCall): android.graphics.Bitmap? =
        presence().withCameraReleased { camera.capture(useFront(call)) }

    /**
     * Bildanalyse: Kamera, „das Bild“ (zuletzt erzeugt/geteilt/empfangen) oder Bildschirm.
     * Online → Cloud-Vision (Streaming-Sprachausgabe), sonst ML Kit auf dem Gerät.
     */
    private suspend fun cameraVision(call: ActionCall, fallbackMode: VisionMode): ActionResult {
        val v = vision ?: return cameraDescribe(call)
        val mode = call.arg("mode").takeIf { it.isNotBlank() }?.let { VisionRequests.mode(it) } ?: fallbackMode
        val source = VisionRequests.source(call.arg("source"))
        val bmp: android.graphics.Bitmap = when (source) {
            VisionSource.CAMERA -> {
                if (presence().privacy) return ActionResult.Failed("Im Privatsphäre-Modus ist die Kamera aus. Sag „Privatsphäre aus“, dann schaue ich hin.")
                if (!hasCamera()) return ActionResult.NeedsPermission(Manifest.permission.CAMERA, cameraPermissionText)
                snap(call) ?: return ActionResult.Failed("Die Kamera ist gerade nicht verfügbar.")
            }
            VisionSource.LATEST -> latestImage?.invoke()
                ?: return ActionResult.Failed("Ich habe gerade kein Bild. Teile eines mit Aether, schick es per Aether Fast Drop oder frag „Was siehst du?“.")
            VisionSource.SCREEN -> com.aether.home.system.AetherAccessibilityService.screenshot()
                ?: return ActionResult.Failed("Für den Bildschirm brauche ich die Bedienungshilfe „Aether – Senden & Sperren“ (Einstellungen → Systemverwaltung, ab Android 11).")
        }
        return try {
            val r = v.analyze(
                bmp,
                // Die ganze Frage mitgeben („Was halte ich in meiner Hand?“, „Warum ist das rot?“).
                com.aether.home.core.vision.VisionRequest(mode, source, call.arg("_input")),
                brief = call.detail == DetailLevel.BRIEF,
                allowCloud = call.arg("setting.vision_cloud") != "false",
            )
            ActionResult.Done(
                r.text,
                card = com.aether.home.media.VisionService.card(r, mode),
                spoken = r.streamed,
            )
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun cameraDescribe(call: ActionCall): ActionResult {
        if (!hasCamera()) return ActionResult.NeedsPermission(Manifest.permission.CAMERA, cameraPermissionText)
        val bmp = snap(call) ?: return ActionResult.Failed("Die Kamera ist gerade nicht verfügbar.")
        return try {
            images.classifyBitmap(bmp, call.arg("model_url")).fold(
                onSuccess = { (top, all) -> ActionResult.Done(com.aether.home.core.images.VisionText.describe(top, all)) },
                onFailure = { ActionResult.Failed(it.message ?: "Bilderkennung fehlgeschlagen.") },
            )
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun cameraRead(call: ActionCall): ActionResult {
        if (!hasCamera()) return ActionResult.NeedsPermission(Manifest.permission.CAMERA, cameraPermissionText)
        val bmp = snap(call) ?: return ActionResult.Failed("Die Kamera ist gerade nicht verfügbar.")
        val text = try { camera.recognizeText(bmp) } finally { bmp.recycle() }
        val readable = text?.let { com.aether.home.core.images.VisionText.readable(it) }.orEmpty()
        return if (readable.isBlank()) ActionResult.Done("Ich sehe keinen lesbaren Text. Halte ihn etwas näher und gerade vor die Kamera.")
        else ActionResult.Done("Da steht: $readable")
    }

    suspend fun takePhotoWithHat(front: Boolean): String {
        val photo = snapshotForSharing(front) ?: return "Die Kamera ist gerade nicht verfügbar."
        try {
            val edited = com.aether.home.media.addPhotoHat(photo)
                ?: return "Ich konnte kein Gesicht erkennen. Schau gerade in die Kamera und versuch es noch einmal."
            return try {
                if (camera.saveToGallery(edited)) "Dein Foto mit Hut liegt in der Galerie unter Bilder/Aether."
                else "Das Foto konnte nicht gespeichert werden."
            } finally {
                edited.recycle()
            }
        } finally {
            photo.recycle()
        }
    }

    private suspend fun cameraPhoto(call: ActionCall): ActionResult {
        if (!hasCamera()) return ActionResult.NeedsPermission(Manifest.permission.CAMERA, "Für Fotos brauche ich die Kamera.")
        val bmp = snap(call) ?: return ActionResult.Failed("Die Kamera ist gerade nicht verfügbar.")
        return try {
            if (call.arg("setting.save_photos") == "false") ActionResult.Done("Klick! (Speichern ist in den Kamera-Einstellungen ausgeschaltet.)")
            else if (camera.saveToGallery(bmp)) ActionResult.Done("Klick! Das Foto liegt in deiner Galerie unter Bilder/Aether.")
            else ActionResult.Failed("Das Foto konnte nicht gespeichert werden.")
        } finally {
            bmp.recycle()
        }
    }
}
