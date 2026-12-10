package com.aether.home.core.images

/**
 * Formuliert das Ergebnis der lokalen Bilderkennung (MobileNet/ImageNet, englische Labels) als kurzen
 * deutschen Satz für „Was siehst du?“. Bewusst ohne Vision-LLM: läuft auch auf 4-GB-Geräten.
 */
object VisionText {

    /** Häufige Alltagsgegenstände (ImageNet-Label → deutsch mit Artikel im Nominativ). */
    private val words: Map<String, String> = mapOf(
        "coffee mug" to "eine Kaffeetasse", "cup" to "eine Tasse", "espresso" to "ein Espresso", "teapot" to "eine Teekanne",
        "coffeepot" to "eine Kaffeekanne", "water bottle" to "eine Wasserflasche", "pop bottle" to "eine Limonadenflasche",
        "beer bottle" to "eine Bierflasche", "wine bottle" to "eine Weinflasche", "beer glass" to "ein Bierglas", "goblet" to "ein Glas",
        "plate" to "ein Teller", "mixing bowl" to "eine Schüssel", "soup bowl" to "eine Suppenschüssel", "frying pan" to "eine Pfanne",
        "wooden spoon" to "ein Kochlöffel", "spatula" to "ein Pfannenwender", "can opener" to "ein Dosenöffner",
        "banana" to "eine Banane", "orange" to "eine Orange", "lemon" to "eine Zitrone", "granny smith" to "ein Apfel",
        "strawberry" to "eine Erdbeere", "pineapple" to "eine Ananas", "broccoli" to "Brokkoli", "cucumber" to "eine Gurke",
        "bell pepper" to "eine Paprika", "mushroom" to "ein Pilz", "pizza" to "eine Pizza", "cheeseburger" to "ein Burger",
        "hotdog" to "ein Hotdog", "pretzel" to "eine Brezel", "bagel" to "ein Bagel", "french loaf" to "ein Baguette",
        "ice cream" to "ein Eis", "chocolate sauce" to "Schokolade",
        "cellular telephone" to "ein Handy", "dial telephone" to "ein Telefon", "ipod" to "ein Musikspieler",
        "remote control" to "eine Fernbedienung", "laptop" to "ein Laptop", "notebook" to "ein Laptop",
        "computer keyboard" to "eine Tastatur", "mouse" to "eine Computermaus", "monitor" to "ein Bildschirm",
        "television" to "ein Fernseher", "screen" to "ein Bildschirm", "desktop computer" to "ein Computer",
        "joystick" to "ein Joystick", "loudspeaker" to "ein Lautsprecher", "microphone" to "ein Mikrofon",
        "modem" to "ein Router", "printer" to "ein Drucker", "hand-held computer" to "ein Tablet",
        "book jacket" to "ein Buch", "comic book" to "ein Comicheft", "envelope" to "ein Briefumschlag", "menu" to "eine Speisekarte",
        "ballpoint" to "ein Kugelschreiber", "fountain pen" to "ein Füller", "pencil box" to "ein Federmäppchen",
        "rubber eraser" to "ein Radiergummi", "binder" to "ein Ordner", "packet" to "eine Packung", "carton" to "ein Karton",
        "sunglasses" to "eine Sonnenbrille", "sunglass" to "eine Sonnenbrille", "wallet" to "ein Geldbeutel", "purse" to "eine Handtasche",
        "backpack" to "ein Rucksack", "umbrella" to "ein Regenschirm", "running shoe" to "ein Turnschuh", "sandal" to "eine Sandale",
        "jersey" to "ein T-Shirt", "sweatshirt" to "ein Pullover", "jean" to "eine Jeans", "sock" to "eine Socke",
        "wool" to "Wolle", "cardigan" to "eine Strickjacke", "trench coat" to "ein Mantel",
        "teddy" to "ein Teddybären", "toilet tissue" to "Toilettenpapier", "paper towel" to "eine Küchenrolle",
        "lighter" to "ein Feuerzeug", "candle" to "eine Kerze", "lampshade" to "eine Lampe", "table lamp" to "eine Tischlampe",
        "wall clock" to "eine Wanduhr", "analog clock" to "eine Uhr", "digital clock" to "ein Wecker", "digital watch" to "eine Armbanduhr",
        "pillow" to "ein Kissen", "quilt" to "eine Decke", "studio couch" to "ein Sofa", "rocking chair" to "ein Schaukelstuhl",
        "folding chair" to "ein Stuhl", "desk" to "ein Schreibtisch", "dining table" to "ein Esstisch", "bookcase" to "ein Bücherregal",
        "pot" to "eine Topfpflanze", "vase" to "eine Vase", "daisy" to "eine Blume", "window shade" to "ein Rollo",
        "sliding door" to "eine Schiebetür", "refrigerator" to "ein Kühlschrank", "microwave" to "eine Mikrowelle",
        "toaster" to "ein Toaster", "washer" to "eine Waschmaschine", "dishwasher" to "eine Spülmaschine",
        "vacuum" to "ein Staubsauger", "iron" to "ein Bügeleisen", "hair dryer" to "ein Föhn", "toothbrush" to "eine Zahnbürste",
        "soap dispenser" to "ein Seifenspender", "lotion" to "eine Creme", "pill bottle" to "eine Tablettendose",
        "band aid" to "ein Pflaster", "syringe" to "eine Spritze", "screwdriver" to "ein Schraubenzieher", "hammer" to "ein Hammer",
        "power drill" to "eine Bohrmaschine", "scissors" to "eine Schere", "safety pin" to "eine Sicherheitsnadel", "padlock" to "ein Vorhängeschloss",
        "key" to "ein Schlüssel", "soccer ball" to "ein Fußball", "tennis ball" to "ein Tennisball", "basketball" to "ein Basketball",
        "bicycle-built-for-two" to "ein Fahrrad", "mountain bike" to "ein Fahrrad", "guitar" to "eine Gitarre", "acoustic guitar" to "eine Gitarre",
        "electric guitar" to "eine E-Gitarre", "violin" to "eine Geige", "grand piano" to "ein Klavier", "upright" to "ein Klavier",
        "christmas stocking" to "ein Weihnachtsstrumpf", "balloon" to "ein Luftballon", "pinwheel" to "ein Windrad",
        "goldfish" to "ein Goldfisch", "hamster" to "ein Hamster", "guinea pig" to "ein Meerschweinchen", "rabbit" to "ein Kaninchen",
        "hare" to "ein Hasen", "teapot" to "eine Teekanne", "plastic bag" to "eine Plastiktüte", "shopping basket" to "ein Einkaufskorb",
    )

    private val cats = setOf("tabby", "tiger cat", "persian cat", "siamese cat", "egyptian cat")

    /**
     * @param top Labels mit Wahrscheinlichkeit, bestes zuerst (englisch, klein).
     * @param allLabels komplette Labelliste des Modells (für die Hunde-Gruppe).
     */
    fun describe(top: List<Pair<String, Float>>, allLabels: List<String>): String {
        val best = top.firstOrNull() ?: return "Ich kann gerade nichts erkennen. Halte es etwas näher und ruhig vor die Kamera."
        val lower = allLabels.map { it.lowercase().trim() }
        val dogStart = lower.indexOf("chihuahua")
        val dogEnd = lower.indexOf("mexican hairless")
        val dogs = if (dogStart >= 0 && dogEnd > dogStart) lower.subList(dogStart, dogEnd + 1).toSet() else emptySet()

        fun german(label: String): String? = when {
            label in cats -> "eine Katze"
            label in dogs -> "ein Hund"
            else -> words[label] ?: words.entries.firstOrNull { (k, _) -> label.split(", ").contains(k) }?.value
        }

        val name = german(best.first)
        val alt = top.drop(1).firstOrNull { it.second >= 0.15f }?.let { german(it.first) }?.takeIf { it != name }
        return when {
            name == null && best.second < 0.3f -> "Ich bin mir nicht sicher, was das ist. Versuch es mit etwas mehr Licht oder näher an der Kamera."
            name == null -> "Ich erkenne etwas, das auf Englisch „${best.first}“ heißt – den deutschen Namen kenne ich dafür noch nicht."
            best.second >= 0.6f -> "Das ist $name."
            best.second >= 0.3f -> "Ich glaube, das ist $name" + (alt?.let { " – oder vielleicht $it" } ?: "") + "."
            else -> "Ich bin unsicher – vielleicht $name" + (alt?.let { " oder $it" } ?: "") + "?"
        }
    }

    /** Erkannten Text zum Vorlesen aufbereiten (Zeilen zusammenführen, Länge begrenzen). */
    fun readable(text: String, maxChars: Int = 600): String {
        val joined = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
            .replace(Regex("\\s+"), " ").replace(Regex("-\\s(?=[a-zäöüß])"), "")
        if (joined.length <= maxChars) return joined
        val cut = joined.take(maxChars)
        val end = cut.lastIndexOfAny(charArrayOf('.', '!', '?'))
        return (if (end > maxChars / 2) cut.substring(0, end + 1) else "$cut …")
    }
}
