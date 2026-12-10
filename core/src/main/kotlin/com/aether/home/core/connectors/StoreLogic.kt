package com.aether.home.core.connectors

/** Store-Kategorien. Die ID steht im Manifest, das Label sieht der Nutzer. */
enum class ConnectorCategory(val id: String, val label: String, val icon: String, val keywords: List<String>) {
    COMMUNICATION("communication", "Kommunikation", "forum", listOf("kommunikation", "nachrichten", "chat", "schreiben")),
    ORGANIZATION("organization", "Organisation", "event", listOf("organisation", "planen", "alltag", "produktivitaet")),
    MEDIA("media", "Medien", "perm_media", listOf("medien", "musik", "bilder", "fotos", "unterhaltung")),
    SMART_HOME("smart_home", "Smart Home", "home", listOf("smart home", "haus", "wohnung", "steuern", "geraete")),
    SYSTEM("system", "System", "tune", listOf("system", "geraet", "apps", "dashboard")),
    OTHER("other", "Sonstiges", "extension", emptyList()),
    ;

    companion object {
        fun fromId(id: String): ConnectorCategory = entries.firstOrNull { it.id == id.lowercase() } ?: OTHER
    }
}

/** Semantische Versionsnummer (1.2.3) – für Anzeige und Vergleich. versionCode bleibt maßgeblich. */
data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int =
        compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)

    override fun toString() = "$major.$minor.$patch"

    companion object {
        private val pattern = Regex("^v?(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?(?:[-+].*)?$")
        fun parse(text: String): SemVer? {
            val m = pattern.matchEntire(text.trim()) ?: return null
            return SemVer(m.groupValues[1].toInt(), m.groupValues[2].ifEmpty { "0" }.toInt(), m.groupValues[3].ifEmpty { "0" }.toInt())
        }
    }
}

/** Unterschiede zwischen zwei Manifest-Versionen – daraus entstehen die „Neu“-Hinweise nach einem Update. */
data class ManifestDiff(
    val addedActions: List<ConnectorAction>,
    val removedActions: List<ConnectorAction>,
    val changedActions: List<ConnectorAction>,
    val addedSettings: List<ConnectorSetting>,
    val addedPermissions: List<String>,
) {
    val isEmpty get() = addedActions.isEmpty() && removedActions.isEmpty() && changedActions.isEmpty() &&
        addedSettings.isEmpty() && addedPermissions.isEmpty()

    fun summary(): String = buildList {
        if (addedActions.isNotEmpty()) add("Neu: " + addedActions.joinToString { it.title })
        if (changedActions.isNotEmpty()) add("Verbessert: " + changedActions.joinToString { it.title })
        if (removedActions.isNotEmpty()) add("Entfernt: " + removedActions.joinToString { it.title })
        if (addedSettings.isNotEmpty()) add("Neue Einstellungen: " + addedSettings.joinToString { it.label })
        if (addedPermissions.isNotEmpty()) add("Neue Berechtigungen: " + addedPermissions.joinToString())
    }.joinToString(" · ").ifEmpty { "Interne Verbesserungen" }

    companion object {
        fun between(old: ConnectorManifest?, new: ConnectorManifest): ManifestDiff {
            if (old == null) return ManifestDiff(new.actions, emptyList(), emptyList(), new.settings, new.permissions)
            val oldActions = old.actions.associateBy { it.id }
            val newActions = new.actions.associateBy { it.id }
            return ManifestDiff(
                addedActions = new.actions.filter { it.id !in oldActions },
                removedActions = old.actions.filter { it.id !in newActions },
                changedActions = new.actions.filter { a -> oldActions[a.id]?.let { it != a } == true },
                addedSettings = new.settings.filter { s -> old.settings.none { it.key == s.key } },
                addedPermissions = new.permissions.filter { it !in old.permissions },
            )
        }
    }
}

/**
 * Store-Suche: durchsucht Name, Suchbegriffe, Kategorie, Beschreibung und Aktionen.
 * Tolerant gegenüber Umlauten (ä/ae), Groß-/Kleinschreibung und Wortendungen:
 * „Nachrichten“ findet „nachricht“, „Nachricht senden“ usw.
 */
object StoreSearch {

    data class Doc(
        val id: String,
        val name: String,
        val category: ConnectorCategory,
        val tags: List<String>,
        val description: String,
        val actionTitles: List<String>,
    )

    data class Hit(val id: String, val score: Int)

    fun search(query: String, docs: List<Doc>, category: ConnectorCategory? = null): List<Hit> {
        val terms = tokens(query)
        return docs.asSequence()
            .filter { category == null || it.category == category }
            .mapNotNull { doc ->
                if (terms.isEmpty()) return@mapNotNull Hit(doc.id, 0)
                val fields = listOf(
                    5 to tokens(doc.name),
                    4 to doc.tags.flatMap { tokens(it) },
                    3 to (tokens(doc.category.label) + doc.category.keywords.flatMap { tokens(it) }),
                    2 to doc.actionTitles.flatMap { tokens(it) },
                    1 to tokens(doc.description),
                )
                var total = 0
                for (term in terms) {
                    // Jeder Suchbegriff muss irgendwo vorkommen (UND-Verknüpfung).
                    val best = fields.maxOf { (weight, words) -> weight * matchQuality(term, words) }
                    if (best == 0) return@mapNotNull null
                    total += best
                }
                Hit(doc.id, total)
            }
            .sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.id })
            .toList()
    }

    /** 3 = exakt, 2 = gleicher Wortstamm, 1 = Präfix (ab 3 Zeichen), 0 = kein Treffer. */
    private fun matchQuality(term: String, words: List<String>): Int {
        var best = 0
        val termStem = stem(term)
        for (w in words) {
            val q = when {
                w == term -> 3
                stem(w) == termStem -> 2
                term.length >= 3 && (w.startsWith(term) || w.startsWith(termStem)) -> 1
                else -> 0
            }
            if (q > best) best = q
            if (best == 3) break
        }
        return best
    }

    fun tokens(text: String): List<String> = fold(text).split(' ').filter { it.isNotBlank() }

    fun fold(text: String): String {
        val sb = StringBuilder(text.length + 8)
        for (c in text.lowercase()) {
            when (c) {
                'ä' -> sb.append("ae")
                'ö' -> sb.append("oe")
                'ü' -> sb.append("ue")
                'ß' -> sb.append("ss")
                in 'a'..'z', in '0'..'9' -> sb.append(c)
                else -> sb.append(' ')
            }
        }
        return sb.toString().trim().replace(Regex(" +"), " ")
    }

    /** Sehr einfacher deutscher Stammformer: entfernt häufige Endungen. */
    fun stem(word: String): String {
        var w = word
        for (suffix in listOf("ungen", "en", "er", "es", "e", "n", "s")) {
            if (w.length > suffix.length + 3 && w.endsWith(suffix)) {
                w = w.dropLast(suffix.length)
                break
            }
        }
        return w
    }
}
