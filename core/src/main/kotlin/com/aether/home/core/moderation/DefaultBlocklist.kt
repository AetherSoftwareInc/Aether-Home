package com.aether.home.core.moderation

/**
 * Minimale, mitgelieferte Basis-Sperrliste (Deutsch/Englisch).
 *
 * PLATZHALTER: Für den produktiven Einsatz eine kuratierte, regelmäßig gepflegte Liste
 * (inkl. Slurs/Hate-Lexika) über `assets/moderation/blocklist_de.txt` ergänzen und
 * idealerweise einen [ToxicityClassifier] (On-Device-Modell) dazuschalten.
 */
object DefaultBlocklist {
    val LINES: List<String> = """
        # --- Beleidigungen ---
        insult:idiot*
        insult:*vollidiot*
        insult:*arschloch*
        insult:*wichser*
        insult:*hurensohn*
        insult:missgeburt*
        insult:spast*
        insult:penner
        insult:fick dich
        insult:halt die fresse
        insult:halt dein maul
        insult:du opfer
        insult:moron
        insult:fuck you
        # --- Drohungen / Gewalt ---
        threat:ich bring dich um
        threat:ich bringe dich um
        threat:ich töte dich
        threat:ich weiß wo du wohnst
        threat:kill yourself
        # --- Hassrede (NS-Parolen sind in DE strafbar; Lexika per Asset ergänzen) ---
        hate:heil hitler
        hate:sieg heil
        hate:juden raus
        hate:ausländer raus
        # --- Ausnahmen gegen Fehlalarme ---
        allow:idiotensicher
        allow:idiotie
        allow:spastik
    """.trimIndent().lines()

    fun create(extraLines: List<String> = emptyList()): Blocklist = Blocklist.parse(LINES + extraLines)
}
