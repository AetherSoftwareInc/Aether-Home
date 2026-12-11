package com.aether.home.core.settings

import com.aether.home.core.connectors.ActionRisk

/*
 * Feine Abstufungen statt nur „Simpel/Erweitert“.
 * Jede Achse ist unabhängig einstellbar: Wie viel sehe ich? Wie ausführlich antwortet Aether?
 * Wie aktiv ist Aether von sich aus? Was darf Aether ohne Rückfrage ausführen?
 */

/** Wie viele Einstellungen sichtbar sind. Jede Option hat eine Mindeststufe. */
enum class ExperienceLevel(val label: String, val description: String) {
    SIMPLE("Einfach", "Nur das Wichtigste – ideal für alle im Haushalt"),
    STANDARD("Standard", "Alltagsoptionen wie Stimme, Ort und Bildschirmschoner"),
    ADVANCED("Erweitert", "Feinsteuerung für Automatisierung, Konnektoren und Energie"),
    EXPERT("Experte", "Alle Optionen inkl. Diagnose, Quellen und Grenzwerte"),
    ;

    fun shows(min: ExperienceLevel) = ordinal >= min.ordinal
}

/** Detailgrad der Antworten (Text und Sprache). */
enum class DetailLevel(val label: String, val description: String) {
    BRIEF("Knapp", "Ein Satz, nur das Ergebnis"),
    BALANCED("Ausgewogen", "Ergebnis plus kurzer Kontext"),
    DETAILED("Ausführlich", "Mit Zusatzinfos, z. B. Vorhersage und Wind"),
    TECHNICAL("Technisch", "Zusätzlich Messwerte, Quellen und Diagnose"),
}

/** Wie aktiv Aether von sich aus ist. */
enum class Proactivity(val label: String, val description: String) {
    RESERVED("Zurückhaltend", "Spricht nur, wenn du fragst"),
    BALANCED("Ausgewogen", "Zeigt Vorschläge, meldet wichtige Updates"),
    PROACTIVE("Proaktiv", "Begrüßt, schlägt Aktionen vor und meldet neue Funktionen"),
}

/** Was Aether bei erkannten Befehlen ohne Rückfrage ausführen darf. */
enum class AutomationLevel(val label: String, val description: String) {
    OFF("Aus", "Konnektoren nur manuell aus dem Store bedienen"),
    ASK("Immer nachfragen", "Jede Aktion vor dem Ausführen bestätigen"),
    SAFE_AUTO("Sichere automatisch", "Abfragen & Medien sofort, Änderungen nach Rückfrage"),
    FULL("Weitgehend automatisch", "Alles außer Nachrichten/E-Mails ohne Rückfrage"),
}

enum class UpdateMode(val label: String) {
    OFF("Aus"),
    NOTIFY("Fragen · im Ruhemodus über WLAN laden"),
    DOWNLOAD_WIFI("Ruhemodus · WLAN"),
    DOWNLOAD_ANY("Ruhemodus · jede Verbindung"),
}

enum class ConnectorUpdateMode(val label: String) {
    OFF("Aus"),
    WIFI("Automatisch über WLAN"),
    ANY("Automatisch (jede Verbindung)"),
}

enum class ActionDecision { EXECUTE, CONFIRM, BLOCKED }

object ActionPolicy {
    /**
     * Entscheidet, ob eine per Sprache/Text erkannte Aktion direkt läuft.
     * Aktionen mit Außenwirkung (Nachrichten, E-Mails) brauchen IMMER eine Bestätigung.
     */
    fun decide(level: AutomationLevel, risk: ActionRisk): ActionDecision = when (level) {
        AutomationLevel.OFF -> ActionDecision.BLOCKED
        AutomationLevel.ASK -> ActionDecision.CONFIRM
        AutomationLevel.SAFE_AUTO -> if (risk == ActionRisk.LOW) ActionDecision.EXECUTE else ActionDecision.CONFIRM
        AutomationLevel.FULL -> if (risk == ActionRisk.HIGH) ActionDecision.CONFIRM else ActionDecision.EXECUTE
    }
}
