# Aether Home

Aether Home ist ein deutschsprachiger Android-Assistent für das stationäre Dashboard und das Handy. Kotlin und Jetpack Compose bilden die gemeinsame Basis.

| Dashboard | Handy |
| --- | --- |
| Aktivierungswort, Musik, Kamera, Wecker und Timer | Geräte verwalten, Bilder ansehen und Dateien per Aether Fast Drop austauschen |
| Große Uhr und Status für Zuhören und Sprechen | Einstellungen und Assistent im Hochformat |

Die Verbindung zwischen Dashboard und Handy funktioniert lokal im WLAN. Installierbare APKs, Versionshinweise und Prüfsummen stehen bei den GitHub Releases. [Aether Home Releases](https://github.com/AetherSoftwareInc/Aether-Home/releases)

---

## Projektstruktur

```
Aether-Home/
├── core/                         Reines Kotlin/JVM – ohne Android, voll unit-getestet
│   └── src/main/kotlin/com/aether/home/core/
│       ├── moderation/           TextNormalizer · Blocklist · SpamGuard · ContentFilter · DefaultBlocklist
│       ├── wakeword/             Phonetics (Aussprache-Normalisierung, Kölner Phonetik) · Matcher · Profile · Calibrator
│       ├── power/                PowerMode / PowerProfile / PowerPolicy
│       ├── screensaver/          20 Tabs · ScreensaverScheduler (Variationen) · MoonPhase
│       └── tts/                  VoicePack-Modell · SpeechTextPreprocessor
├── app/
│   ├── src/main/AndroidManifest.xml    Landscape-Lock, Berechtigungen, kein Backup
│   ├── src/main/assets/
│   │   ├── moderation/blocklist_de.txt  erweiterbare Sperrliste
│   │   └── voices/catalog.json          Katalog herunterladbarer Stimmpakete
│   └── src/main/java/com/aether/home/
│       ├── AetherApp.kt · MainActivity.kt   Single-Activity, immersiv, Idle-Erkennung
│       ├── di/AppContainer.kt               manuelle DI + Vordergrund-Laufzeit
│       ├── data/                            Settings (DataStore) · HttpClient · Connectivity · Wetter · News
│       ├── system/SystemControllers.kt      Akku/Energiesparmodus · PowerModeController · IdleController
│       ├── moderation/ModerationService.kt  Android-Hülle um den Inhaltsfilter
│       ├── voice/tts/                       VoiceEngine · SystemTts · NeuralVoiceEngine · VoicePackManager · VoiceController
│       ├── voice/wakeword/                  AndroidSpeechSource · WakeWordController
│       ├── assistant/                       AssistantBrain (KI-Schnittstelle) · AssistantViewModel
│       └── ui/                              Root · Onboarding · Command Center · Bildschirmschoner · Einstellungen
└── .github/workflows/android.yml       CI: core-Tests + Debug-APK
```

## Bauen

Voraussetzungen: Android Studio (Ladybug oder neuer) bzw. JDK 17+ und Android SDK 35.

```bash
./gradlew :core:test           # Logik-Tests, laufen ohne Emulator
./gradlew :app:assembleDebug   # APK → app/build/outputs/apk/debug/
```

Versionen stehen zentral in `gradle/libs.versions.toml` (AGP 8.7.3, Kotlin 2.1.0, Compose BOM 2024.12.01). Bei Bedarf dort anheben.

## APK bauen, Updates & gespeicherte Einstellungen

**APK bauen** (Android Studio oder Kommandozeile, mit Android SDK 35):
```bash
./gradlew :app:assembleRelease   # → app/build/outputs/apk/release/app-release.apk (signiert, verkleinert)
./gradlew :app:assembleDebug     # → app/build/outputs/apk/debug/app-debug.apk
```

**Einstellungen bleiben bei jedem Update erhalten.** Alles, was du einstellst, liegt lokal in DataStore:
Zustimmung zu den Rechtstexten, Energiemodus, Wake-Word an/aus, Empfindlichkeit, angelernte Aussprache und Gegenbeispiele, gewählte Stimme, Sprechtempo, Download über mobile Daten, Ort fürs Wetter und Nachrichtenquelle.
Heruntergeladene Stimmpakete liegen in `files/voices/` und bleiben ebenfalls erhalten. Android behält diese Daten bei einem Update, wenn drei Bedingungen erfüllt sind:

1. **Gleiche `applicationId`** (`com.aether.home`) – nie ändern.
2. **Gleicher Signaturschlüssel.** `app/build.gradle.kts` signiert Debug- *und* Release-Builds mit dem Schlüssel aus `keystore.properties` → `signing/aether-release.jks`. Beide Dateien sind absichtlich **nicht im Git** (das Repo ist öffentlich). **Sicher aufbewahren!** Ohne diesen Schlüssel kann keine künftige Version als Update installiert werden; man müsste deinstallieren, und dann sind die Einstellungen weg.
3. **`versionCode` erhöhen** bei jeder neuen Version (`app/build.gradle.kts`).

Für spätere Versionen mit neuen oder umgebauten Einstellungen gilt (siehe `data/SettingsMigrations.kt`):
- Bestehende Schlüssel und den Dateinamen `aether_settings` nie umbenennen. Neue Einstellungen bekommen einfach einen Default.
- Ist ein Umbau nötig, `CURRENT_SCHEMA` erhöhen und einen Migrationsschritt ergänzen. Er läuft automatisch genau einmal nach dem Update.

**Auto-Update (später):** Vorgesehen ist ein `UpdateChecker`. Er liest eine Versions-JSON von deinem Server, vergleicht den `versionCode`, lädt die APK und installiert sie über `PackageInstaller` (Berechtigung `REQUEST_INSTALL_PACKAGES`). Bei Vertrieb über Google Play übernimmt Play das, In-App-Updates gehen über die Play Core API. Weil alle Versionen mit demselben Schlüssel signiert sind, bleiben die Einstellungen auch dabei erhalten.

---

## Kernkomponenten

### 1. Landscape-Lock (drei Ebenen)
| Ebene | Wo | Was |
|---|---|---|
| 1 | `AndroidManifest.xml` | `screenOrientation="sensorLandscape"`, `configChanges` (keine Neuerstellung → kein Neuladen von Modellen), `resizeableActivity="false"` |
| 2 | `MainActivity.onCreate` | `requestedOrientation = SCREEN_ORIENTATION_SENSOR_LANDSCAPE` zur Laufzeit |
| 3 | `ui/components/Common.kt` → `LandscapeOnly` | Wenn das System die Sperre übergeht (Split-Screen, Freeform), erscheint ein Hinweis statt eines kaputten Hochformat-Layouts |

Weil die App eine **Single-Activity** ist, gilt das automatisch für Onboarding, Hauptbildschirm, Bildschirmschoner, Einstellungen und künftige Module.
⚠️ **Android 16 / targetSdk 36:** Auf großen Displays (≥ 600 dp) ignoriert das System Orientierungs-Sperren. Das Manifest enthält das temporäre Opt-out `PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY`; Ebene 3 fängt den Rest ab. Aktuell ist `targetSdk = 35`.

### 2. Onboarding, Rechtliches & Moderation
- `ui/onboarding/OnboardingScreen.kt`: zweispaltig. Links Begrüßung + 3 Kernpunkte, rechts Karten mit **Kurzfassung** und Button **„Volltext anzeigen“** (`AnimatedVisibility` + `expandVertically`), unten **„Ich habe verstanden“**. Die Einblendung ist gestaffelt animiert, im Energiesparmodus ohne Animation.
- `LegalTexts.kt`: Nutzungsregeln, Datenschutz, Impressum. Wenn du `VERSION` erhöhst, erscheint das Onboarding erneut. Jederzeit über Menü → „Nutzungsregeln & Datenschutz“ erreichbar.
- **Inhaltsfilter** (`core/moderation`), läuft komplett lokal:
  1. `TextNormalizer` hebelt Umgehungen aus: `1d10t`, `I.d.i.o.t`, `i d i o t`, `Idiiiot`, Umlaute.
  2. `Blocklist`: exakte Wörter, Präfixe, Teilwörter (`*arschloch*` trifft auch Komposita), Phrasen, **Allowlist** gegen Fehlalarme (`idiotensicher`).
  3. Optional ein `ToxicityClassifier` (On-Device-ML). **PLATZHALTER**
  4. `SpamGuard`: Rate-Limit, Wiederholungen, Überlänge, Link-Flut, durchgehende Großbuchstaben, Zeichen-Flut.
  Geprüft wird **vor** dem Senden an die KI (`checkInput`) und **nach** der Antwort (`checkOutput`). Blockierte Texte werden weder angezeigt noch gespeichert noch weitergegeben.

### 3. Command Center
`ui/home/CommandCenterScreen.kt` zeigt oben eine eigene, minimale Statusleiste mit **hellem Menü-Icon** links (weiß, heller Kreis mit Rand, 48 dp). Rechts davon stehen Energiemodus, Online-Status, Akku und Uhr. Darunter liegen das Assistent-Panel (Chat, Texteingabe, Mikrofon) sowie Kacheln für Wetter, Nachrichten, Bildschirmschoner und Module. Die System-Bars sind ausgeblendet (immersiv).

### 4. Bildschirmschoner mit 20 Karten
- `IdleController` erkennt Inaktivität über `MainActivity.dispatchTouchEvent`. Das Timeout kommt aus dem Energieprofil (45–90 s). Dialoge und Spracheingaben „halten“ das Display wach.
- `core/screensaver/ScreensaverScheduler`:
  - Jeder Durchlauf zeigt **alle 20 Karten** in **neu gemischter** Reihenfolge, nie zweimal dieselbe hintereinander.
  - Jede Karte sieht pro Durchlauf **garantiert anders** aus (Layout *oder* Dekoration). Dazu kommen subtile Variationen: Farbton ±18°, Position ±25 %, Größe ±4 %, Eckenradius.
  - Die Positionsvariation wirkt zugleich als **OLED-Einbrennschutz**.
- Karten: Uhrzeit, Datum, Wetter, Vorhersage, Sonne, Schlagzeile, Nachrichten-Überblick, Läuft gerade, Musik-Empfehlung, Hör-Tipp, Zitat, Aether-Tipp, Wusstest du?, System, Netzwerk, Energiemodus, Weltzeit, Mondphase (lokal berechnet), Atempause, Jahresfortschritt.
- Online-Karten werden übersprungen, solange keine (auch keine zwischengespeicherten) Daten vorliegen. Vier Layouts (`CENTERED`, `HERO_LEFT`, `SPLIT`, `CORNER`) rendern das einheitliche `TabContent`.

### 5. Wake-Word „Aether“ & Stimme
**Zweistufiges Konzept** (`voice/wakeword/WakeWordController.kt`):
1. **Audio → Kandidat:** Die Referenz-Implementierung nutzt den Android-`SpeechRecognizer` (On-Device bevorzugt, N-Best-Ergebnisse). **PLATZHALTER** für den Produktivbetrieb: ein Keyword-Spotter (openWakeWord, sherpa-onnx KWS, Porcupine) mit ca. 1 % CPU, der den Recognizer erst bei einem Treffer startet.
2. **Kandidat → Entscheidung:** `core/wakeword/WakeWordMatcher`
   - `PronunciationNormalizer`: „Aether“, „Äther“, „Ether“, „Aetha“ und „Ätha“ werden alle zu `eta`.
   - Ähnlichkeit = 60 % Schreibweise (Levenshtein) + 40 % Klang (**Kölner Phonetik**).
   - Ausgelöst wird nur, wenn die Ähnlichkeit ≥ Schwelle ist (0,70–0,90, über die Empfindlichkeit einstellbar) **und** der Kandidat näher am Wake-Word liegt als an jedem Gegenbeispiel.
   - Ergebnis aus den Tests: „Harald“ erreicht ca. 30 % und wird sicher ignoriert. „Peter“, „Wetter“, „Esther“, „etwa“ und „Theater“ lösen nicht aus.
   - „Aether, wie spät ist es?“: Der Befehl nach dem Wake-Word wird direkt verarbeitet.
- **Kalibrierung** (Einstellungen → Assistent → „Aussprache anlernen“, `WakeWordCalibrator`):
  - Hörproben: Transkribiert der Erkenner dein „Aether“ z. B. regelmäßig als „Ätna“, wird diese Variante als Alias gelernt, sofern sie plausibel ähnlich ist. Sonst kannst du sie bewusst übernehmen.
  - Gegenproben: Namen oder Wörter, die nie auslösen sollen.
  - Gespeichert werden nur Text-Varianten, **keine Audioaufnahmen**. Mit „Erkennung testen“ siehst du, ob ein gesprochenes Wort auslösen würde und mit welcher Ähnlichkeit.

**Sprachausgabe** (`voice/tts/`):
- `VoiceEngine` ist die austauschbare Schnittstelle. `VoiceController` wählt die Engine und fällt bei Problemen automatisch zurück.
- `SystemTtsEngine` wählt gezielt die **höchstwertige installierte deutsche Offline-Stimme** statt der Standardstimme.
- `NeuralVoiceEngine` spielt Piper/VITS-Stimmpakete über **sherpa-onnx**. **PLATZHALTER:** Das AAR einbinden; der Aufruf ist im Code vorbereitet, `PcmPlayer` ist fertig.
- `VoicePackManager` lädt Pakete aus `assets/voices/catalog.json` nach Bedarf herunter (standardmäßig nur über WLAN), prüft die SHA-256-Summe und kann sie wieder löschen. So bleibt das APK klein.
- `SpeechTextPreprocessor`: „z. B.“ wird zu „zum Beispiel“, „-3 °C“ zu „minus 3 Grad“, Markdown und URLs werden entfernt. Der Text wird satzweise ausgegeben, damit die Wiedergabe schneller startet.

### 6. Energiemodi, Netzwerk & Berechtigungen
- `core/power`: Ein einziges `PowerProfile` steuert Animationen, Idle-Timeout, Kartenwechsel, Aktualisierungsintervall, dauerhaftes Wake-Word, Display-an und Helligkeit des Bildschirmschoners.
  | | Leistung | Ausgewogen | Akku sparen |
  |---|---|---|---|
  | Animationen | 100 % | 80 % | aus |
  | Kartenwechsel | 12 s | 18 s | 30 s |
  | Inhalte aktualisieren | 15 min | 30 min | 60 min |
  | Wake-Word dauerhaft | ja | ja | nein (Push-to-Talk) |
  „Automatisch“: Energiesparmodus des Systems oder Akku ≤ 20 % → Akku sparen; am Netzteil → Leistung. Zusätzlich wird „Animationen entfernen“ aus den Android-Bedienungshilfen respektiert.
- **Hintergrundaktivität:** Alles läuft über `repeatOnLifecycle(STARTED)`. In der App ist **keine** Hintergrundarbeit und **kein** Mithören im Hintergrund vorgesehen.
- **Netzwerk:** `HttpClient` liefert typisierte Fehler (`OFFLINE`, `TIMEOUT`, `HTTP`, …). Die letzten Daten bleiben bei Fehlern erhalten und werden mit „Stand hh:mm“ angezeigt. Ein Offline-Banner bietet „Erneut versuchen“, und bei wiederkehrender Verbindung wird automatisch neu geladen.
- **Berechtigungen** (Einstellungen → Berechtigungen): Mikrofon und ungefährer Standort werden **kontextbezogen** angefragt. Die Ansicht zeigt den Zweck, den Status und bei dauerhafter Ablehnung einen Sprung in die Android-Einstellungen.

---

## Platzhalter & externe Anbindungen

| Bereich | Datei | Empfehlung |
|---|---|---|
| KI-Modell | `assistant/AssistantBrain.kt` | MediaPipe LLM Inference (Gemma), llama.cpp (GGUF), Gemini Nano/AICore. Online-API nur über eigenen Proxy, **nie API-Keys in der App** |
| Toxizitäts-Modell | `moderation/ModerationService.kt` | MediaPipe Text Classifier / kleines ONNX-Modell als `ToxicityClassifier` |
| Sperrliste | `assets/moderation/blocklist_de.txt` | kuratierte Liste inkl. Hate-Lexika ergänzen |
| Keyword-Spotter | `voice/wakeword/WakeWordController.kt` | openWakeWord / sherpa-onnx KWS / Porcupine als Stufe 1 |
| Neuronale TTS | `voice/tts/NeuralVoiceEngine.kt` | sherpa-onnx AAR (`app/libs`) + `tokens.txt`/`espeak-ng-data` je Paket |
| Stimmpaket-Katalog | `assets/voices/catalog.json` | auf eigenem CDN spiegeln, `sha256` eintragen, Lizenzen prüfen |
| Nachrichten | `data/SettingsRepository.kt` (`DEFAULT_NEWS_FEED`) | beliebiger RSS/Atom-Feed (HTTPS) |
| Medien „Läuft gerade“ / Musik | `ui/screensaver/ScreensaverContent.kt` | MediaSession/NotificationListener bzw. Streaming-API |
| Module / Smart-Home | `ui/home/CommandCenterScreen.kt` | als weitere Compose-Screens einhängen |
| Rechtstexte / Impressum | `ui/onboarding/LegalTexts.kt` | juristisch prüfen, Anbieterdaten eintragen |
| Release-Signatur | `app/build.gradle.kts` | eigene `signingConfig` |

## Performance-Maßnahmen
- Wenige Abhängigkeiten: kein Hilt, kein Retrofit/OkHttp, keine Navigation-Library, nur `material-icons-core`. In Release-Builds laufen R8 und Resource-Shrinking.
- Die Logik in `:core` ist testbar und frei von Android-Overhead.
- Recomposition wird klein gehalten: Uhr-Ticker warten exakt auf Sekunde bzw. Minute und betreffen nur ihr eigenes Composable. Pulsier-Animationen werden erst in der Draw-Phase gelesen (`graphicsLayer`). Im Bildschirmschoner ist nur die sichtbare Karte komponiert.
- Flows nutzen `WhileSubscribed`, sodass Netzwerk- und Akku-Callbacks im Hintergrund abgemeldet werden. Der Chatverlauf ist begrenzt (60 Nachrichten).
- TTS und Modelle werden erst bei Bedarf initialisiert. `numThreads = 2` lässt CPU für andere KI-Aufgaben frei.
- Empfehlung als nächster Schritt: ein Baseline Profile (`androidx.baselineprofile`) für einen schnelleren Kaltstart.

## Datenschutz in Kürze
Es gibt kein Tracking, keine Analyse- oder Werbe-SDKs und kein Konto. Cloud-Backup und Geräteübertragung sind deaktiviert (`data_extraction_rules.xml`). Für das Wetter werden die Koordinaten auf ca. 1 km gerundet. Das Mikrofon ist nur im Vordergrund und nach Freigabe aktiv, die Spracherkennung läuft bevorzugt auf dem Gerät.
