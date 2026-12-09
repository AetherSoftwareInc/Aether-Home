package com.aether.home.data.content

/**
 * Lokal mitgelieferte Inhalte für den Bildschirmschoner – funktionieren komplett offline.
 * PLATZHALTER: Musik-/Hör-Empfehlungen sind generisch; echte Empfehlungen über eine
 * Streaming-/Medien-API (oder MediaSession des Geräts) anbinden.
 */
object LocalContent {

    data class Quote(val text: String, val author: String)

    val quotes = listOf(
        Quote("Es ist nicht genug zu wissen, man muss auch anwenden; es ist nicht genug zu wollen, man muss auch tun.", "Johann Wolfgang von Goethe"),
        Quote("Nicht weil es schwer ist, wagen wir es nicht, sondern weil wir es nicht wagen, ist es schwer.", "Seneca"),
        Quote("Man sieht nur mit dem Herzen gut. Das Wesentliche ist für die Augen unsichtbar.", "Antoine de Saint-Exupéry"),
        Quote("Die Grenzen meiner Sprache bedeuten die Grenzen meiner Welt.", "Ludwig Wittgenstein"),
        Quote("Phantasie ist wichtiger als Wissen, denn Wissen ist begrenzt.", "Albert Einstein"),
        Quote("Nichts im Leben muss man fürchten, man muss es nur verstehen.", "Marie Curie"),
    )

    val tips = listOf(
        "Sag „Aether“ und direkt danach deine Frage – z. B. „Aether, wie wird das Wetter?“",
        "Reagiert Aether nicht zuverlässig? Unter Einstellungen → Assistent die Aussprache anlernen.",
        "Im Modus „Akku sparen“ hört Aether nicht dauerhaft mit – tippe dann aufs Mikrofon.",
        "Neuronale Stimmen kannst du unter Einstellungen → Stimme herunterladen und wieder löschen.",
        "Tippe auf die Wetterkachel, um die Daten sofort zu aktualisieren.",
        "Der Bildschirmschoner verschiebt Karten leicht – das schützt OLED-Displays vor Einbrennen.",
    )

    val funFacts = listOf(
        "Ein Oktopus hat drei Herzen und blaues Blut.",
        "Ein Tag auf der Venus dauert länger als ein Venus-Jahr.",
        "Bananen sind botanisch gesehen Beeren – Erdbeeren dagegen nicht.",
        "Der Eiffelturm ist im Sommer durch die Wärmeausdehnung einige Zentimeter höher.",
        "Licht der Sonne braucht etwa acht Minuten bis zur Erde.",
        "Honig verdirbt bei richtiger Lagerung praktisch nie.",
    )

    /** Stimmungs-Empfehlungen nach Tageszeit (Stunde 0–23). */
    fun musicFor(hour: Int): Pair<String, List<String>> = when (hour) {
        in 5..10 -> "Sanft in den Tag" to listOf("Akustik & Singer-Songwriter", "Lo-Fi Morning", "Leichter Jazz")
        in 11..16 -> "Fokus & Flow" to listOf("Instrumental / Post-Rock", "Ambient Electronica", "Klassik für Konzentration")
        in 17..21 -> "Feierabend" to listOf("Neo-Soul", "Indie-Pop", "Chill House")
        else -> "Zur Ruhe kommen" to listOf("Ambient", "Klavier solo", "Naturgeräusche")
    }

    val listeningIdeas = listOf(
        "Wissenschafts-Podcast" to "Kurze Folgen über Alltagsphänomene",
        "Hörbuch-Klassiker" to "Ein Kapitel zum Abschalten",
        "Nachrichten-Update" to "5-Minuten-Überblick des Tages",
        "Sprachkurs" to "10 Minuten Vokabeln nebenbei",
    )
}
