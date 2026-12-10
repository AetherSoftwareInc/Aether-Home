package com.aether.home.core.vision

import com.aether.home.core.connectors.StoreSearch

/*
 * Bildanalyse: online über ein Cloud-Vision-Modell, offline über leichte ML-Kit-Bausteine
 * (Texterkennung, Bild-Labels, Barcode/QR) – nie ein schweres lokales Vision-LLM.
 */

enum class VisionMode { DESCRIBE, IDENTIFY, READ, EXPLAIN, ANALYZE }

/** Woher kommt das Bild? */
enum class VisionSource { CAMERA, LATEST, SCREEN }

data class VisionRequest(val mode: VisionMode, val source: VisionSource, val question: String = "")

object VisionRequests {

    fun mode(value: String): VisionMode = VisionMode.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) } ?: VisionMode.DESCRIBE

    fun source(value: String): VisionSource = when (value.trim().lowercase()) {
        "latest", "image", "bild", "drop" -> VisionSource.LATEST
        "screen", "bildschirm", "screenshot" -> VisionSource.SCREEN
        else -> VisionSource.CAMERA
    }

    /** Erkennt Modus und Quelle aus einem Satz (für Kamera-Befehle und Share-Sheet-Bilder). */
    fun parse(text: String): VisionRequest {
        val f = " " + StoreSearch.fold(text) + " "
        val mode = when {
            Regex(" (lies|vorlesen|vor lesen|was steht|steht da|text) ").containsMatchIn(f) -> VisionMode.READ
            Regex(" (erklaer\\w*|was bedeutet|wie funktioniert|was heisst) ").containsMatchIn(f) -> VisionMode.EXPLAIN
            Regex(" (analysier\\w*|auswert\\w*|genau an|im detail|beschreib\\w*) ").containsMatchIn(f) -> VisionMode.ANALYZE
            Regex(" (was ist das|was halte ich|was hab ich|was habe ich|welche\\w* \\w+ ist das) ").containsMatchIn(f) -> VisionMode.IDENTIFY
            else -> VisionMode.DESCRIBE
        }
        val source = when {
            Regex(" (bildschirm\\w*|screenshot\\w*|display) ").containsMatchIn(f) -> VisionSource.SCREEN
            Regex(" (das|dieses|letzte\\w*|empfangene\\w*|geschickte\\w*|generierte\\w*) (bild|foto|screenshot)").containsMatchIn(f) -> VisionSource.LATEST
            else -> VisionSource.CAMERA
        }
        return VisionRequest(mode, source, text.trim())
    }

    /** Anweisung an das Vision-Modell. */
    fun prompt(r: VisionRequest, brief: Boolean): String {
        val length = if (brief) "Antworte in höchstens zwei kurzen Sätzen." else "Antworte in höchstens fünf Sätzen."
        val task = when (r.mode) {
            VisionMode.DESCRIBE -> "Beschreibe natürlich und konkret, was auf dem Bild zu sehen ist. Nenne das Wichtigste zuerst."
            VisionMode.IDENTIFY -> "Was ist der Hauptgegenstand im Bild? Nenne ihn klar und ergänze einen hilfreichen Satz dazu (z. B. wofür man ihn benutzt)."
            VisionMode.READ -> "Lies den gesamten gut lesbaren Text auf dem Bild wortgetreu in sinnvoller Lesereihenfolge vor. Gib nur den Text wieder, ohne Einleitung. Ist kein Text erkennbar, sag das in einem Satz."
            VisionMode.EXPLAIN -> "Erkläre verständlich, was auf dem Bild zu sehen ist und was es bedeutet bzw. wie es funktioniert. Bei Schildern, Anleitungen, Formularen oder Diagrammen: erkläre den Inhalt."
            VisionMode.ANALYZE -> "Analysiere das Bild: Inhalt, wichtige Details, erkennbarer Text und was daraus folgt."
        }
        val personal = if (r.source == VisionSource.CAMERA) " Das Bild kommt von der Frontkamera und zeigt meist die Person, die fragt: „ich“, „mein“, „meine Hand“, „mein Kopf“ meinen diese Person im Bild." else ""
        val askTask = if (r.question.isNotBlank() && r.mode != VisionMode.READ)
            "Wenn der Nutzer etwas Bestimmtes fragt, beantworte genau diese Frage des Nutzers anhand des Bildes – direkt, konkret und ehrlich. Ist etwas nicht zu erkennen, sag das und was stattdessen zu sehen ist.$personal" else null
        val q = r.question.takeIf { it.isNotBlank() && r.mode != VisionMode.READ }?.let { "\nFrage des Nutzers: „$it“" }.orEmpty()
        val limit = if (r.mode == VisionMode.READ) "" else " $length"
        return "Du bist Aether, ein Sprachassistent. Deine Antwort wird vorgelesen: Deutsch, keine Listen, kein Markdown, keine Emojis.$limit\n$task${askTask?.let { " $it" }.orEmpty()}$q"
    }
}

/** Ein erkannter Barcode/QR-Code (ML Kit). */
data class CodeHit(val format: String, val value: String, val kind: String = "text")

/** Formuliert das Offline-Ergebnis (ML Kit) als deutschen Satz. */
object OfflineVision {

    /** Häufige ML-Kit-Bildlabels (englisch) → deutsch. Unbekannte bleiben englisch. */
    private val de: Map<String, String> = mapOf(
        "person" to "eine Person", "people" to "Menschen", "smile" to "ein Lächeln", "selfie" to "ein Selfie", "hand" to "eine Hand",
        "beard" to "ein Bart", "hair" to "Haare", "eyelash" to "Wimpern", "skin" to "Haut", "tattoo" to "ein Tattoo",
        "dog" to "ein Hund", "cat" to "eine Katze", "bird" to "ein Vogel", "horse" to "ein Pferd", "fish" to "ein Fisch",
        "insect" to "ein Insekt", "butterfly" to "ein Schmetterling", "pet" to "ein Haustier", "flower" to "eine Blume",
        "plant" to "eine Pflanze", "tree" to "ein Baum", "grass" to "Gras", "leaf" to "ein Blatt", "garden" to "ein Garten",
        "food" to "Essen", "fruit" to "Obst", "vegetable" to "Gemüse", "bread" to "Brot", "cake" to "Kuchen", "pizza" to "eine Pizza",
        "cookie" to "ein Keks", "coffee" to "Kaffee", "drink" to "ein Getränk", "wine" to "Wein", "beer" to "Bier", "cup" to "eine Tasse",
        "glass" to "ein Glas", "bottle" to "eine Flasche", "plate" to "ein Teller", "bowl" to "eine Schüssel", "cutlery" to "Besteck",
        "car" to "ein Auto", "bicycle" to "ein Fahrrad", "motorcycle" to "ein Motorrad", "bus" to "ein Bus", "train" to "ein Zug",
        "airplane" to "ein Flugzeug", "boat" to "ein Boot", "wheel" to "ein Rad", "vehicle" to "ein Fahrzeug",
        "building" to "ein Gebäude", "house" to "ein Haus", "room" to "ein Raum", "kitchen" to "eine Küche", "bathroom" to "ein Badezimmer",
        "bedroom" to "ein Schlafzimmer", "window" to "ein Fenster", "door" to "eine Tür", "stairs" to "eine Treppe", "bridge" to "eine Brücke",
        "road" to "eine Straße", "city" to "eine Stadt", "sky" to "Himmel", "cloud" to "Wolken", "sunset" to "ein Sonnenuntergang",
        "mountain" to "ein Berg", "lake" to "ein See", "sea" to "das Meer", "beach" to "ein Strand", "snow" to "Schnee", "river" to "ein Fluss",
        "table" to "ein Tisch", "chair" to "ein Stuhl", "couch" to "ein Sofa", "bed" to "ein Bett", "desk" to "ein Schreibtisch",
        "furniture" to "Möbel", "shelf" to "ein Regal", "lamp" to "eine Lampe", "curtain" to "ein Vorhang", "sink" to "ein Waschbecken",
        "computer" to "ein Computer", "laptop" to "ein Laptop", "keyboard" to "eine Tastatur", "mobile phone" to "ein Handy",
        "television" to "ein Fernseher", "monitor" to "ein Bildschirm", "screen" to "ein Bildschirm", "camera" to "eine Kamera",
        "headphones" to "Kopfhörer", "musical instrument" to "ein Musikinstrument", "guitar" to "eine Gitarre", "piano" to "ein Klavier",
        "book" to "ein Buch", "paper" to "Papier", "poster" to "ein Plakat", "newspaper" to "eine Zeitung", "menu" to "eine Speisekarte",
        "clothing" to "Kleidung", "shoe" to "ein Schuh", "hat" to "ein Hut", "glasses" to "eine Brille", "sunglasses" to "eine Sonnenbrille",
        "bag" to "eine Tasche", "jacket" to "eine Jacke", "jeans" to "eine Jeans", "dress" to "ein Kleid", "watch" to "eine Uhr",
        "toy" to "ein Spielzeug", "teddy bear" to "ein Teddybär", "ball" to "ein Ball", "balloon" to "ein Luftballon", "flag" to "eine Flagge",
        "christmas" to "Weihnachtsdeko", "candle" to "eine Kerze", "box" to "eine Kiste", "umbrella" to "ein Regenschirm",
        "sports" to "Sport", "team" to "eine Mannschaft", "stadium" to "ein Stadion", "pool" to "ein Pool", "museum" to "ein Museum",
        "statue" to "eine Statue", "painting" to "ein Gemälde", "art" to "Kunst", "comics" to "ein Comic", "toile" to "ein Muster",
        "handbag" to "eine Handtasche", "jewelry" to "Schmuck", "ring" to "ein Ring", "money" to "Geld", "receipt" to "ein Kassenbon",
    )

    fun german(label: String): String = de[label.lowercase().trim()] ?: label

    /**
     * @param text erkannter Text (OCR), [labels] Bild-Labels mit Sicherheit 0..1, [codes] Barcodes/QR-Codes.
     */
    fun compose(mode: VisionMode, text: String?, labels: List<Pair<String, Float>>, codes: List<CodeHit>): String {
        val readable = text?.let { readable(it) }.orEmpty()
        val codePart = codes.firstOrNull()?.let { c ->
            when (c.kind) {
                "url" -> "Ich sehe einen QR-Code mit dem Link ${c.value}."
                "wifi" -> "Ich sehe einen QR-Code mit WLAN-Zugangsdaten."
                "product" -> "Ich sehe einen Produkt-Barcode: ${c.value}."
                else -> "Ich sehe einen ${if (c.format == "QR_CODE") "QR-Code" else "Barcode"}: ${c.value.take(120)}."
            }
        }
        if (mode == VisionMode.READ) {
            return when {
                readable.isNotBlank() -> "Da steht: $readable"
                codePart != null -> codePart
                else -> "Ich sehe keinen lesbaren Text. Halte ihn etwas näher und gerade vor die Kamera."
            }
        }
        val good = labels.filter { it.second >= 0.6f }.sortedByDescending { it.second }.map { german(it.first) }.distinct().take(4)
        val parts = mutableListOf<String>()
        if (good.isNotEmpty()) parts += "Ich erkenne ${joinGerman(good)}."
        codePart?.let { parts += it }
        if (readable.isNotBlank()) parts += "Darauf steht: ${readable.take(if (mode == VisionMode.DESCRIBE) 160 else 400)}"
        if (parts.isEmpty()) return "Ich kann gerade nichts Eindeutiges erkennen. Versuch es mit mehr Licht oder etwas näher."
        if (mode == VisionMode.EXPLAIN || mode == VisionMode.ANALYZE) parts += "Für eine genaue Erklärung brauche ich Internet und die Cloud-KI."
        return parts.joinToString(" ")
    }

    private fun joinGerman(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " und " + items.last()
    }

    /** OCR-Text vorlesbar machen: Zeilen zusammenführen, Müll entfernen, begrenzen. */
    fun readable(raw: String, max: Int = 600): String {
        val lines = raw.lines().map { it.trim() }.filter { l -> l.length >= 2 && l.count { it.isLetterOrDigit() } * 2 >= l.length }
        val joined = lines.joinToString(". ") { it.trimEnd('.', ',') }.replace(Regex("\\s+"), " ").trim()
        return if (joined.length <= max) joined else joined.take(max).substringBeforeLast(' ') + " …"
    }
}
