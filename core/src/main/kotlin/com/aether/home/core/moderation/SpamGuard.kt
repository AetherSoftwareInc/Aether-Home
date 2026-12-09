package com.aether.home.core.moderation

/**
 * Zustandsbehafteter Spam-Schutz für Nutzereingaben (Chat & KI-Prompts):
 * Rate-Limit, Wiederholungen, Überlänge, Link-Flut, "Schreien" und Zeichen-Flut.
 *
 * Läuft komplett lokal; es werden nur normalisierte Kurzformen der letzten
 * Nachrichten im RAM gehalten (keine Speicherung, kein Tracking).
 */
class SpamGuard(
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxMessagesPerWindow: Int = 6,
    private val windowMs: Long = 20_000,
    private val maxRepeats: Int = 2,
    private val repeatWindowMs: Long = 60_000,
    private val maxLength: Int = 2_000,
    private val maxLinks: Int = 3,
) {
    private val history = ArrayDeque<Pair<Long, String>>()
    private val link = Regex("(https?://|www\\.)", RegexOption.IGNORE_CASE)

    /** @return Begründung für den Nutzer, falls blockiert – sonst `null`. */
    @Synchronized
    fun check(original: String, normalizedKey: String): String? {
        val now = clock()
        while (history.isNotEmpty() && now - history.first().first > repeatWindowMs) history.removeFirst()

        if (original.length > maxLength) return "Die Nachricht ist zu lang (max. $maxLength Zeichen)."
        if (link.findAll(original).count() > maxLinks) return "Zu viele Links in einer Nachricht."

        val letters = original.filter { it.isLetter() }
        if (letters.length >= 16 && letters.count { it.isUpperCase() } > letters.length * 0.85) {
            return "Bitte nicht in Großbuchstaben „schreien“."
        }
        if (isCharFlood(original)) return "Zeichen-Flut erkannt."

        if (history.count { now - it.first <= windowMs } >= maxMessagesPerWindow) {
            return "Zu viele Nachrichten in kurzer Zeit – bitte einen Moment warten."
        }
        if (normalizedKey.isNotEmpty() && history.count { it.second == normalizedKey } >= maxRepeats) {
            return "Dieselbe Nachricht wurde bereits mehrfach gesendet."
        }
        history.addLast(now to normalizedKey)
        return null
    }

    private fun isCharFlood(text: String): Boolean {
        val compact = text.filterNot { it.isWhitespace() }
        if (compact.length < 20) return false
        val top = compact.groupingBy { it }.eachCount().maxOf { it.value }
        return top > compact.length * 0.6
    }
}
