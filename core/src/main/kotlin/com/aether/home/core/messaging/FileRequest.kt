package com.aether.home.core.messaging

import com.aether.home.core.connectors.StoreSearch

/*
 * „Schick das Bild / die Präsentation an Anna per WhatsApp“: Welche Art Datei ist gemeint?
 * Die App sucht danach die passende Datei (zuletzt per Aether Fast Drop empfangen, neuestes Foto)
 * oder öffnet die Dateiauswahl, gefiltert auf diesen Typ.
 */
enum class FileKind(val label: String, val mimeTypes: List<String>) {
    IMAGE("Bild", listOf("image/*")),
    VIDEO("Video", listOf("video/*")),
    PRESENTATION(
        "Präsentation",
        listOf(
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.ms-powerpoint",
            "application/vnd.oasis.opendocument.presentation",
            "application/pdf",
        ),
    ),
    PDF("PDF", listOf("application/pdf")),
    DOCUMENT(
        "Dokument",
        listOf(
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel",
            "application/vnd.oasis.opendocument.text",
            "text/plain",
        ),
    ),
    ANY("Datei", listOf("*/*")),
}

enum class FileSource {
    /** Neueste passende Datei (Foto aus der Galerie / Aether Fast Drop-Eingang). */
    LATEST,
    /** Dateiauswahl öffnen. */
    PICK,
    /** Gerade mit der Kamera aufgenommenes Foto. */
    CAMERA,
}

data class FileRequest(val kind: FileKind, val source: FileSource)

object FileRequests {

    /** Freitext („das letzte Foto“, „die Präsentation“, „ein Dokument“) → Art + Quelle. */
    fun parse(text: String): FileRequest {
        val f = " " + StoreSearch.fold(text) + " "
        val kind = when {
            Regex(" (praesentation\\w*|folien|pptx?|powerpoint|slides) ").containsMatchIn(f) -> FileKind.PRESENTATION
            Regex(" (pdf\\w*) ").containsMatchIn(f) -> FileKind.PDF
            Regex(" (bild\\w*|foto\\w*|photo\\w*|screenshot\\w*|selfie\\w*) ").containsMatchIn(f) -> FileKind.IMAGE
            Regex(" (video\\w*|film\\w*|clip\\w*) ").containsMatchIn(f) -> FileKind.VIDEO
            Regex(" (dokument\\w*|datei\\w*|word|excel|tabelle\\w*|brief\\w*|rechnung\\w*) ").containsMatchIn(f) ->
                if (Regex(" datei\\w* ").containsMatchIn(f) && !Regex(" (dokument|word|excel|tabelle|brief|rechnung)").containsMatchIn(f)) FileKind.ANY else FileKind.DOCUMENT
            else -> FileKind.ANY
        }
        val source = when {
            Regex(" (aufnehmen|knipsen|jetzt ein foto|neues foto|mach ein foto) ").containsMatchIn(f) -> FileSource.CAMERA
            Regex(" (letzte\\w*|neueste\\w*|aktuelle\\w*|gerade|eben|zuletzt|empfangen\\w*|generiert\\w*|erstellt\\w*|gemalt\\w*) ").containsMatchIn(f) -> FileSource.LATEST
            // „das Bild“ (bestimmter Artikel) = das zuletzt gesehene/empfangene; „ein Bild“ = auswählen
            kind == FileKind.IMAGE && Regex(" (das|dieses|dies) ").containsMatchIn(f) -> FileSource.LATEST
            else -> FileSource.PICK
        }
        return FileRequest(kind, source)
    }

    private val extMime = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp", "gif" to "image/gif", "heic" to "image/heic",
        "mp4" to "video/mp4", "3gp" to "video/3gpp", "webm" to "video/webm",
        "pdf" to "application/pdf",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odp" to "application/vnd.oasis.opendocument.presentation",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "odt" to "application/vnd.oasis.opendocument.text",
        "txt" to "text/plain", "csv" to "text/csv",
        "m4a" to "audio/mp4", "mp3" to "audio/mpeg", "ogg" to "audio/ogg", "wav" to "audio/wav",
        "zip" to "application/zip",
    )

    fun mimeForName(name: String): String = extMime[name.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"

    fun extensionFor(mime: String): String = extMime.entries.firstOrNull { it.value == mime }?.key ?: "bin"

    fun matches(kind: FileKind, mime: String): Boolean = kind == FileKind.ANY || kind.mimeTypes.any { pattern ->
        if (pattern.endsWith("/*")) mime.startsWith(pattern.dropLast(1)) else mime.equals(pattern, ignoreCase = true)
    }

    /** WhatsApp-JID aus internationaler Nummer („4917012345678@s.whatsapp.net“) – öffnet direkt den Chat. */
    fun whatsappJid(intlPhone: String): String? = intlPhone.filter { it.isDigit() }.takeIf { it.length >= 8 }?.let { "$it@s.whatsapp.net" }
}
