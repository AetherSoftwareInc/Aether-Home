package com.aether.home.data

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey

/**
 * UPDATE-SICHERE EINSTELLUNGEN
 *
 * Alle Einstellungen liegen in DataStore (`files/datastore/aether_settings.preferences_pb`).
 * Android behält diese Datei bei jedem App-Update – solange
 *   1. die applicationId gleich bleibt ("com.aether.home") und
 *   2. das Update mit DEMSELBEN Schlüssel signiert ist (siehe app/build.gradle.kts, keystore.properties).
 *
 * Regeln für künftige Versionen:
 *   - Bestehende Schlüssel NIE umbenennen oder ihren Typ ändern – nur neue hinzufügen.
 *   - Neue Einstellungen bekommen einen Default in [AppSettings]; alte Installationen erhalten ihn automatisch.
 *   - Muss doch etwas umgebaut werden: [CURRENT_SCHEMA] erhöhen und hier einen Migrationsschritt ergänzen.
 *     Die Migration läuft genau einmal beim ersten Lesen nach dem Update, danach nie wieder.
 */
object SettingsMigrations {

    /** Version des Einstellungs-Formats (nicht der App-Version!). */
    const val CURRENT_SCHEMA = 2

    val SCHEMA_KEY = intPreferencesKey("settings_schema_version")

    /** Schritt n hebt das Schema von n auf n+1. */
    private val steps: Map<Int, (androidx.datastore.preferences.core.MutablePreferences) -> Unit> = mapOf(
        // 0 -> 1: Installationen ohne Schema-Marker (Version 0.1.0) – Daten bleiben unverändert, nur Marker setzen.
        0 to { _ -> },
        // 1 -> 2 (App 0.2.0): neue Einstellungen (Stufen, Automatisierung, Updates) kommen mit Defaults dazu.
        // Stimmpakete haben ein neues Format (inkl. tokens.txt/espeak-ng-data) – alte Downloads werden
        // vom VoicePackManager als „nicht installiert“ erkannt; die gewählte Stimme bleibt gespeichert.
        1 to { _ -> },
        // Beispiel für später:
        // 1 to { p -> p[stringPreferencesKey("place")]?.let { p[stringPreferencesKey("place_name")] = it } },
    )

    val all: List<DataMigration<Preferences>> = listOf(
        object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences): Boolean =
                (currentData[SCHEMA_KEY] ?: 0) < CURRENT_SCHEMA

            override suspend fun migrate(currentData: Preferences): Preferences {
                val prefs = currentData.toMutablePreferences()
                var version = prefs[SCHEMA_KEY] ?: 0
                while (version < CURRENT_SCHEMA) {
                    steps[version]?.invoke(prefs)
                    version++
                }
                prefs[SCHEMA_KEY] = CURRENT_SCHEMA
                return prefs.toPreferences()
            }

            override suspend fun cleanUp() = Unit
        },
    )
}
