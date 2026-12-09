package com.aether.home.ui.onboarding

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.vector.ImageVector

data class LegalSection(
    val id: String,
    val title: String,
    val icon: ImageVector,
    val summary: List<String>,
    val fullText: String,
)

/**
 * Rechtstexte. Erhöhe [VERSION], wenn sich Inhalte wesentlich ändern –
 * dann erscheint das Onboarding beim nächsten Start erneut zur Bestätigung.
 *
 * PLATZHALTER: Texte vor Veröffentlichung juristisch prüfen lassen, Impressum ausfüllen.
 * Für Mehrsprachigkeit nach res/values(-xx)/strings.xml verschieben.
 */
object LegalTexts {
    const val VERSION = 1
    const val LAST_UPDATED = "Dezember 2026"

    val sections = listOf(
        LegalSection(
            id = "rules",
            title = "Nutzungsregeln",
            icon = Icons.Default.Warning,
            summary = listOf(
                "Respektvoller Umgang – keine Beleidigungen, Hassrede, Drohungen oder Spam.",
                "Solche Eingaben werden lokal erkannt und nicht an die KI weitergegeben.",
                "KI-Antworten können falsch sein und ersetzen keine fachliche Beratung.",
            ),
            fullText = """
                1. Geltungsbereich
                Diese Regeln gelten für alle Funktionen von Aether Home, insbesondere für Texteingaben, Spracheingaben und Anfragen an den KI-Assistenten „Aether“.

                2. Respektvoller Umgang
                Nicht erlaubt sind: Beleidigungen, Hassrede und Diskriminierung (z. B. wegen Herkunft, Religion, Geschlecht, sexueller Orientierung oder Behinderung), Drohungen und Gewaltaufrufe, Belästigung, sexualisierte Inhalte gegenüber Dritten, Spam sowie Inhalte, die gegen geltendes Recht verstoßen.

                3. Inhaltsfilter
                Eingaben und KI-Antworten werden vor der Verarbeitung automatisch und ausschließlich auf deinem Gerät geprüft. Erkannte Verstöße werden blockiert und nicht an ein KI-Modell oder einen Online-Dienst übermittelt. Blockierte Inhalte werden nicht gespeichert. Der Filter kann sich irren; formuliere eine fälschlich blockierte Nachricht in dem Fall bitte um.

                4. Grenzen der KI
                Antworten des Assistenten werden automatisch erzeugt und können unvollständig, veraltet oder falsch sein. Sie ersetzen keine medizinische, rechtliche, finanzielle oder sonstige fachliche Beratung. Triff wichtige Entscheidungen nicht allein auf Basis von KI-Antworten.

                5. Missbrauch
                Bei wiederholtem Spam (z. B. sehr viele oder identische Nachrichten in kurzer Zeit) werden Eingaben vorübergehend gedrosselt.
            """.trimIndent(),
        ),
        LegalSection(
            id = "privacy",
            title = "Datenschutz",
            icon = Icons.Default.Lock,
            summary = listOf(
                "Kein Tracking, keine Werbung, keine Analyse- oder Werbe-SDKs, kein Konto nötig.",
                "Einstellungen, Sprachprofil und Stimmpakete bleiben auf dem Gerät.",
                "Mikrofon und Standort nur nach deiner Freigabe und nur für die jeweilige Funktion.",
            ),
            fullText = """
                Verantwortlich: siehe Impressum.

                Welche Daten verarbeitet werden
                • Lokal auf dem Gerät: Einstellungen, dein Wake-Word-Profil (gelernte Aussprache-Varianten als Text, keine Audioaufnahmen), heruntergeladene Stimmpakete und der Gesprächsverlauf der aktuellen Sitzung (nur im Arbeitsspeicher, max. 60 Nachrichten).
                • Mikrofon (optional): wird nur zur Erkennung des Aktivierungsworts und deiner Sprachbefehle genutzt, solange die App im Vordergrund ist. Audio wird von Aether nicht gespeichert. Die Spracherkennung erfolgt über den Spracherkennungsdienst deines Geräts – bevorzugt offline. Ist keine Offline-Erkennung verfügbar, kann der Anbieter dieses Dienstes (z. B. Google) Audiodaten verarbeiten.
                • Standort (optional): Nur ein ungefährer, auf ca. 1 km gerundeter Standort für das lokale Wetter. Alternativ kannst du eine Stadt manuell wählen.

                Online-Dienste
                Für aktuelle Inhalte werden Anfragen ohne Nutzerkennung, ohne Cookies und ohne Werbe-IDs gesendet. Dabei erhält der jeweilige Anbieter technisch bedingt deine IP-Adresse:
                • Wetter: Open-Meteo (gerundete Koordinaten)
                • Nachrichten: der eingestellte RSS-Feed (Standard: tagesschau.de)
                • Stimmpakete: der Download-Server des jeweiligen Pakets (nur bei aktivem Download)
                • KI-Online-Abfragen: nur falls ein Online-Modell eingerichtet ist und ausschließlich nach bestandener Inhaltsprüfung.

                Keine Weitergabe, kein Tracking
                Es sind keine Analyse-, Crash-Reporting- oder Werbe-SDKs eingebunden. Cloud-Backups der App-Daten sind deaktiviert.

                Deine Rechte
                Du hast nach DSGVO das Recht auf Auskunft, Berichtigung, Löschung, Einschränkung der Verarbeitung, Datenübertragbarkeit und Widerspruch sowie ein Beschwerderecht bei einer Aufsichtsbehörde. Alle lokal gespeicherten Daten löschst du jederzeit über Android-Einstellungen → Apps → Aether Home → Speicher → Daten löschen. Berechtigungen kannst du dort ebenfalls jederzeit widerrufen.
            """.trimIndent(),
        ),
        LegalSection(
            id = "imprint",
            title = "Impressum & Hinweise",
            icon = Icons.Default.Info,
            summary = listOf(
                "Anbieterangaben und Kontakt.",
                "Open-Source-Komponenten und Lizenzen.",
            ),
            fullText = """
                Anbieter (PLATZHALTER – bitte ausfüllen)
                [Name / Firma]
                [Straße Hausnummer]
                [PLZ Ort]
                E-Mail: [kontakt@example.com]

                Hinweise
                Wetterdaten: Open-Meteo.com (CC BY 4.0). Nachrichten: jeweiliger Feed-Anbieter. Neuronale Stimmen: siehe Lizenzangabe des jeweiligen Stimmpakets.
                Diese App verwendet Open-Source-Software (u. a. AndroidX, Jetpack Compose, Kotlin – Apache License 2.0).
            """.trimIndent(),
        ),
    )
}
