package com.aether.home.core.images

import com.aether.home.core.connectors.StoreSearch

/**
 * Übersetzt deutsche Suchbegriffe („Katze“, „Hund“, „Strand“) in die englischen Klassen
 * des lokalen Bildklassifikators (ImageNet-Labels) und bewertet Treffer.
 * Alles läuft auf dem Gerät – es verlässt kein Bild und kein Suchbegriff das Gerät.
 */
object ImageQuery {

    /** Deutscher Begriff (gefaltet, ohne Umlaute) -> englische Label-Stichwörter. */
    private val vocabulary: Map<String, List<String>> = mapOf(
        "katze" to listOf("@cat"), "kater" to listOf("@cat"), "kaetzchen" to listOf("@cat"), "mieze" to listOf("@cat"),
        "hund" to listOf("@dog"), "welpe" to listOf("@dog"), "hunde" to listOf("@dog"),
        "vogel" to listOf("@bird"), "voegel" to listOf("@bird"),
        "pferd" to listOf("sorrel", "horse", "zebra"), "kuh" to listOf("ox", "cow"), "schaf" to listOf("ram", "sheep"),
        "fisch" to listOf("goldfish", "tench", "shark", "fish", "eel", "puffer", "sturgeon", "gar"),
        "hase" to listOf("hare", "rabbit", "angora"), "kaninchen" to listOf("rabbit", "hare"),
        "baer" to listOf("bear"), "affe" to listOf("monkey", "chimpanzee", "gorilla", "orangutan", "macaque", "baboon"),
        "schmetterling" to listOf("butterfly", "admiral", "monarch", "ringlet", "lycaenid"),
        "auto" to listOf("@car"), "autos" to listOf("@car"), "wagen" to listOf("@car"),
        "fahrrad" to listOf("bicycle", "tricycle", "unicycle", "mountain bike"), "motorrad" to listOf("motor scooter", "moped", "crash helmet"),
        "zug" to listOf("train", "locomotive", "streetcar", "passenger car"), "flugzeug" to listOf("airliner", "warplane", "airship", "wing"),
        "boot" to listOf("boat", "canoe", "speedboat", "yawl", "catamaran", "trimaran", "gondola", "schooner", "liner"),
        "schiff" to listOf("liner", "container ship", "schooner", "pirate", "aircraft carrier"),
        "strand" to listOf("seashore", "sandbar", "beach"), "meer" to listOf("seashore", "sandbar", "breakwater", "promontory"),
        "berg" to listOf("alp", "volcano", "valley", "cliff"), "berge" to listOf("alp", "volcano", "valley", "cliff"),
        "see" to listOf("lakeside", "boathouse"), "wald" to listOf("valley", "lakeside"),
        "blume" to listOf("daisy", "sunflower", "rose", "orchid", "lady's slipper", "rapeseed"), "blumen" to listOf("daisy", "sunflower", "rose", "orchid", "rapeseed"),
        "pizza" to listOf("pizza"), "essen" to listOf("@food"), "kuchen" to listOf("trifle", "chocolate sauce", "ice cream", "bagel"),
        "obst" to listOf("banana", "orange", "lemon", "pineapple", "strawberry", "granny smith", "pomegranate", "fig"),
        "kaffee" to listOf("espresso", "coffee mug", "cup"), "wein" to listOf("red wine", "wine bottle"), "bier" to listOf("beer bottle", "beer glass"),
        "haus" to listOf("boathouse", "home", "mobile home", "patio", "palace", "castle"), "schloss" to listOf("castle", "palace"),
        "kirche" to listOf("church", "monastery", "mosque"), "bruecke" to listOf("suspension bridge", "steel arch bridge", "viaduct"),
        "schnee" to listOf("alp", "ski", "snowmobile", "snowplow", "dogsled"), "weihnachten" to listOf("christmas stocking", "@xmas"),
        "computer" to listOf("laptop", "desktop computer", "notebook", "monitor", "keyboard", "mouse"), "handy" to listOf("cellular telephone", "iPod"),
        "buch" to listOf("book jacket", "comic book", "bookshop"), "uhr" to listOf("analog clock", "digital clock", "wall clock", "stopwatch", "digital watch"),
        "gitarre" to listOf("acoustic guitar", "electric guitar"), "klavier" to listOf("grand piano", "upright"),
        "ball" to listOf("soccer ball", "basketball", "tennis ball", "volleyball", "golf ball", "rugby ball", "baseball"),
        "baby" to listOf("crib", "cradle", "bassinet", "diaper", "pacifier"),
    )

    private val catLabels = listOf("tabby", "tiger cat", "persian cat", "siamese cat", "egyptian cat")
    private val carLabels = listOf(
        "sports car", "convertible", "cab", "jeep", "limousine", "minivan", "model t", "racer", "beach wagon",
        "ambulance", "police van", "pickup", "car wheel", "grille", "station wagon",
    )
    private val birdLabels = listOf(
        "cock", "hen", "ostrich", "goldfinch", "house finch", "junco", "indigo bunting", "robin", "bulbul", "jay", "magpie",
        "chickadee", "water ouzel", "kite", "bald eagle", "vulture", "great grey owl", "peacock", "quail", "partridge",
        "african grey", "macaw", "cockatoo", "lorikeet", "coucal", "bee eater", "hornbill", "hummingbird", "jacamar",
        "toucan", "drake", "merganser", "goose", "black swan", "white stork", "black stork", "spoonbill", "flamingo",
        "heron", "egret", "bittern", "crane", "limpkin", "bustard", "pelican", "king penguin", "albatross",
    )
    private val foodLabels = listOf(
        "pizza", "cheeseburger", "hotdog", "burrito", "bagel", "pretzel", "carbonara", "potpie", "meat loaf",
        "guacamole", "consomme", "hot pot", "ice cream", "trifle", "french loaf", "mashed potato", "plate",
    )
    private val xmasLabels = listOf("christmas stocking", "candle", "ornament")

    /**
     * @param labels die Labels des Modells in Original-Reihenfolge – daraus wird die Hunde-Gruppe
     *               (ImageNet: „Chihuahua“ … „Mexican hairless“) robust bestimmt.
     */
    class Vocabulary(labels: List<String>) {
        private val lower = labels.map { it.lowercase().trim() }
        private val dogs: Set<String> = run {
            val start = lower.indexOf("chihuahua")
            val end = lower.indexOf("mexican hairless")
            if (start >= 0 && end > start) lower.subList(start, end + 1).toSet() else emptySet()
        }

        /** Alle englischen Labels, die für den deutschen Suchbegriff gelten. */
        fun labelsFor(query: String): Set<String> {
            val out = mutableSetOf<String>()
            for (token in StoreSearch.tokens(query)) {
                val keys = variants(token).firstNotNullOfOrNull { vocabulary[it] } ?: listOf(token)
                for (k in keys) {
                    when (k) {
                        "@cat" -> out += catLabels
                        "@dog" -> out += dogs
                        "@car" -> out += carLabels
                        "@bird" -> out += birdLabels
                        "@food" -> out += foodLabels
                        "@xmas" -> out += xmasLabels
                        else -> out += lower.filter { it == k || it.split(", ", " ").contains(k) || (k.length > 4 && k in it) }
                    }
                }
            }
            return out
        }

        fun isKnownTerm(query: String): Boolean = StoreSearch.tokens(query).any { t -> variants(t).any { vocabulary.containsKey(it) } }

        /** „katzen“ -> katzen, katz, katze, katze … (Plural-/Endungsvarianten). */
        private fun variants(t: String): List<String> {
            val stem = StoreSearch.stem(t)
            return listOf(t, stem, stem + "e", t.dropLast(1), t.dropLast(2)).filter { it.length >= 2 }.distinct()
        }
    }

    /**
     * Bewertet ein Bild: Summe der Wahrscheinlichkeiten passender Labels (0..1)
     * plus Bonus, wenn der Begriff im Dateinamen oder Album vorkommt.
     */
    fun score(imageLabels: List<Pair<String, Float>>, wanted: Set<String>, query: String, fileName: String, album: String): Float {
        var s = imageLabels.filter { it.first.lowercase() in wanted }.sumOf { it.second.toDouble() }.toFloat()
        val terms = StoreSearch.tokens(query)
        val meta = StoreSearch.tokens("$fileName $album")
        if (terms.isNotEmpty() && terms.all { t -> meta.any { it.startsWith(StoreSearch.stem(t)) } }) s += 0.6f
        return s
    }
}
