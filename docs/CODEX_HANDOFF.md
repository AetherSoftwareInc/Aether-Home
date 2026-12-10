# Übergabe an Codex – Aether Home (Android)

Stand: 10.12.2026. Diese Datei fasst zusammen, was du über die App, die Arbeitsumgebung und die offenen Aufgaben wissen musst.
Die Besitzerin (Elisa) schreibt locker auf Deutsch; antworte ihr auch so.

---

## 1. Was die App ist

**Aether Home** ist ein Sprachassistent und Smart-Home-Dashboard für Android (Paket `com.aether.home`, Kotlin, Jetpack Compose, Material 3).
Er läuft als Wand-/Tisch-Dashboard (stationär, Querformat) oder auf dem Handy (Mobil-Modus).

Was er kann:
- Sprachsteuerung mit Aktivierungswort
- Chat mit KI: Cloud über Groq / xAI Grok / Google Gemini, oder lokal mit llama.cpp/MediaPipe
- Skills als „Konnektoren“ aus einem eigenen Store (JSON-Manifeste)
- Wetter, Nachrichten, Timer/Listen, Musiksteuerung, Kamera-Beschreibung, Bildgenerator, Übersetzer
- Fernsteuerung von PC und Server (Wake-on-LAN, Webhooks, SSH)

## 2. Repo und Branches

- GitHub: `AetherSoftwareInc/Aether-Home`
- **Standard-Branch: `ccr-49447db3-wkhic5`.** Das ist nicht `main`, auch wenn `main` in einigen URLs vorkommt.
- Arbeitsbranch mit allen aktuellen Änderungen: **`fix/regex-closing-brace-crash`**. Er ist noch **nicht gemerged**, es gibt noch keinen PR.
  Commits (alt → neu):
  1. Skill-Absturz behoben (Regex `}` escapen, siehe 7.1)
  2. API-Key nie in Release-APKs
  3. Auto-Moderation für lokale Testbuilds abschaltbar
  4. Handy-Layout (Hochformat) + immer Frontkamera
  5. Cloud-KI: Groq, xAI Grok, Google Gemini statt SambaNova
  6. Spotify: „Spiele …“, Playlists, „Spotify“ zum Fortsetzen
  7. Spracherkennung online statt erzwungen offline
  8. Startseite: aufgeräumtes Querformat für Handys
  9. Aktivierungswort wählbar (Aether / Hey Aether / Jarvis / Computer)
  10. Groq-Modelle aktualisiert (Qwen 3.8)

### Module
- `core/`: reine Kotlin-Logik ohne Android, mit Unit-Tests (`core/src/test`). Enthält Connector-Manifeste, CommandMatcher, Cloud-Routing (`core/cloud/CloudAi.kt`), Wake-Word-Matching (`core/wakeword`) und Tools (Spotify-Helfer in `core/tools/Tools.kt`).
- `app/`: Android-Teil. Wichtige Pakete:
  - `ai/`: `CloudLlm.kt` (Cloud-Anfragen, Streaming), `AiAssistant.kt` (Cloud oder lokal)
  - `assistant/`: `AssistantViewModel.kt` (Herz der Befehlsverarbeitung), `AssistantBrain.kt` (Regel-Antworten ohne KI)
  - `connectors/`: ActionExecutor und Builtins. `ToolsBuiltins.kt` enthält Spotify, Remote und Übersetzer.
  - `voice/wakeword/`:
    - `KeywordSpotterEngine.kt`: Offline-Keyword-Spotter mit sherpa-onnx
    - `WakeWordController.kt`
    - `AndroidSpeechSource.kt`: Android SpeechRecognizer
  - `ui/`: Compose-Screens. `ui/home/CommandCenterScreen.kt` ist die Startseite.
  - `data/SettingsRepository.kt`: alle Einstellungen (DataStore)
  - `di/AppContainer.kt`: Verdrahtung
- `store/`: Konnektor-Store.
  - `store/connectors/<id>/manifest.json`, dazu `store/index.json` mit SHA-256-Hashes.
  - Nach jeder Manifest-Änderung `python -I tools/build_store_index.py` ausführen.
  - Danach `store/index.json` **auf LF-Zeilenenden** zurückwandeln (`.gitattributes`: `store/** -text`), sonst stimmen die Hashes nicht.
  - Die `versionCode` des Manifests erhöhen.
  - Die App lädt den Store-Index online von `raw.githubusercontent.com/.../main/store/index.json` und `.../ccr-49447db3-wkhic5/store/index.json` (`BuildConfig.STORE_INDEX_URLS` in `app/build.gradle.kts`). Eine Offline-Kopie ist eingebaut (Gradle-Task `syncStoreAssets`).
- CI (`.github/workflows/android.yml`):
  - Baut bei **jedem Push auf jeden Branch** und erstellt ein **öffentliches GitHub-Release**. Darüber holt sich die App ihr Auto-Update.
  - Die Release-APK ist der Debug-Build.
  - Die CI hat keine API-Keys.

## 3. Bauen und Testen (Elisas Windows-PC)

- **JDK 17 nötig.** Mit dem JBR 25 aus Android Studio scheitert Gradle 8.14 mit „25.0.4“. Elisas PC hat ein Temurin 17 im Claude-Scratchpad. Nimm irgendein JDK 17 und setze `JAVA_HOME`.
- `ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk`
- Build und Tests:
  ```
  gradlew.bat :core:test :app:assembleDebug -Paether.versionCode=211 -Paether.versionName=0.9.17-fix
  ```
  `versionCode` hochzählen; zuletzt installiert war 210.
- adb: `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`. Es liegt nicht im PATH, und `gh` ist nicht installiert.
- Geräte:
  - **Galaxy A13** per USB, Seriennummer `RFCTA1N45YD`, Android 13, 1600×720 quer. **Elisa will, dass immer auf dem A13 getestet wird.**
  - Galaxy A56 per WLAN-Debugging (`adb-R5CY9230QRA-…`), Android 17. Es zeigt eine 16-KB-Page-Size-Warnung (noch offen).
- Installieren: `adb -s RFCTA1N45YD install -r app\build\outputs\apk\debug\app-debug.apk`
- Fallen:
  - Ein lokal gebautes APK ist anders signiert als das CI-APK. Wechselst du zwischen beiden, kommt `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Dann vorher deinstallieren.
  - Deinstallieren geht nur, wenn Aether unter *Einstellungen → Sicherheit → Geräteadministrator-Apps* **nicht** aktiv ist. Sonst kommt `DELETE_FAILED_DEVICE_POLICY_MANAGER`.
  - Abstürze lesen: `adb logcat -b crash -d`
  - Einstellungen lesen (nur Debug-Build): `adb exec-out "run-as com.aether.home sh -c 'cat files/datastore/*.preferences_pb'"`
  - Die Android-ICU-Regex ist strenger als die der JVM. Ein unescaptes `}` nach einer Gruppe stürzt auf dem Gerät ab, obwohl die JVM-Unit-Tests grün sind. Darum in Regex immer `\\}` schreiben.
- Screenshots: `adb exec-out screencap -p > shot.png`
  - Regel von Elisa: Schreibt sie „jtz“, sofort einen Screenshot machen und auf ihre Nachricht mit 👍 (geklappt) oder 👎 (fehlgeschlagen) reagieren, nicht mit 👀.
  - Die App auf ihrem Handy nicht schließen oder bedienen, während sie es benutzt.

## 4. API-Keys – Sicherheitsregeln

- Keys stehen **nur** in `local.properties` (gitignored): `groq.key=…`, `xai.key=…`, `google.key=…`, außerdem `aether.moderation=false`.
  Alternativ gehen Umgebungsvariablen `GROQ_API_KEY` / `XAI_API_KEY` / `GOOGLE_API_KEY`.
- `app/build.gradle.kts` schreibt sie als `BuildConfig.GROQ_DEFAULT_KEY` usw. nur in **Debug**-Builds. Der `release`-buildType setzt sie fest auf `""` und `MODERATION_ENABLED` auf `true`.
- Beim Start übernimmt `CloudLlm.start()` die Build-Keys mit `settings.seedCloudKeys(...)` in die Einstellungen, aber nur wenn dort noch keiner steht.
- **Niemals** einen Key committen, in Logs ausgeben oder in einen Release-/CI-Build bringen. Ein lokal gebautes Test-APK enthält Keys und darf nicht weitergegeben werden.
- Ein Groq-Key steht in Elisas `local.properties` und funktioniert. Getestet mit `GET https://api.groq.com/openai/v1/models`.

## 5. Cloud-KI (Stand jetzt)

- `core/cloud/CloudAi.kt`:
  - `enum CloudProvider` mit GROQ (Standard), XAI und GOOGLE. Jeder Eintrag hat baseUrl, Standard- und Ersatzmodelle sowie Hinweise für die Modellsuche.
  - `AiRouter.decide()` wählt CLOUD, LOCAL oder NONE.
  - `CloudApi` baut den Request-Body (OpenAI-kompatibel, SSE-Streaming).
- Groq bietet Stand Dez. 2026 nur noch `qwen/qwen3.8-27b` (kann auch Bilder), `openai/gpt-oss-120b`/`-20b` und einige Spezialmodelle an. Llama 3.3 gibt es nicht mehr.
- Gemini läuft über `https://generativelanguage.googleapis.com/v1beta/openai` mit `reasoning_effort: low`.
- Lehnt der Anbieter alle bekannten Modelle ab, sucht `CloudLlm.discoverModel()` über `GET /models` ein passendes.
- Einstellungen → KI → Cloud-KI: Anbieter-Chips, Key-Feld pro Anbieter.

## 6. Offene Aufgaben (Priorität von oben nach unten)

### 6.1 BUG: „Dafür brauche ich KI …“, obwohl ein Groq-Key drin ist
Elisa meldet: Auf dem A13 mit Groq-Key antwortet Aether mit „Dafür brauche ich KI: Hinterlege unter Einstellungen → KI einen API-Key …“.
Ein Request mit demselben Key und `qwen/qwen3.8-27b` (Streaming) funktioniert per curl einwandfrei. Das Problem liegt also in der App.

Was bisher bekannt ist:
- Der Text kommt aus `LocalRulesBrain.reply()` (`assistant/AssistantBrain.kt:53`).
- In `AssistantViewModel` (um Zeile 328) passiert Folgendes: `aiActive = c.ai.available()`. Ist das true, wird `answerWithAi()` aufgerufen. **Liefert `answerWithAi` false**, z. B. weil `c.ai.answer()` null zurückgibt, wenn die Cloud scheitert und kein lokales Modell da ist, fällt der Code still auf `brain.reply()` zurück. Dann erscheint genau diese irreführende Meldung, und der echte Cloud-Fehler wird verschluckt.
- Auf dem A13 sind in den Einstellungen gesetzt: `cloud_api_key_groq` (gefüllt), `cloud_key_seeded`, `privacy_mode=false`. `cloud_provider` ist nicht gesetzt, also gilt der Standard GROQ.

Prüfen:
1. Liefert `ai.available()` true? Prüfe `connectivity.currentlyOnline()` und `health.blocked()`.
2. Was passiert in `AiAssistant.answer()` / `CloudLlm.stream()`?
   - Klappt das SSE-Parsing mit Groq-Chunks? Der erste Chunk hat `content: ""`, und es gibt ein zusätzliches `x_groq`-Feld.
   - Kommt eine Exception, ein Timeout oder `MODEL`?
3. Logging mit eigenem Tag einbauen (ohne Key!) und auf dem A13 nachstellen.
4. Den Fallback reparieren: Wenn ein Key da ist, aber die Cloud scheitert, soll der echte Grund angezeigt werden, z. B. „Cloud-KI (Groq) antwortet nicht: …“, und nicht „Dafür brauche ich KI“.

### 6.2 BUG: Spotify-Steuerung geht nicht, Aether sagt nur „App öffnen“
Gewünschtes Verhalten:
- „Spiele Queen“ → „Okay, ich spiele Queen auf Spotify.“ Dann spielt es, und Aether bleibt im Vordergrund.
- „Spiele die Playlist Chill“ → sucht die Playlist und spielt sie.
- Nur „Spotify“ oder „Aether, Spotify“ → setzt das zuletzt Gehörte fort und sagt an, was läuft, wie Alexa. Beispiel: „Okay, Dein Mix der Woche auf Spotify.“

Implementiert ist das in `connectors/ToolsBuiltins.kt`:
- Builtin `spotify.play` setzt über die laufende `MediaSession` von Spotify fort (`playFromSearch` / `play`). Läuft Spotify nicht, nimmt es `MEDIA_PLAY_FROM_SEARCH` mit Paket `com.spotify.music`.
- Builtin `media.play_search` wird für „Spiele …“ aus dem Musik-Konnektor benutzt.
- Manifeste: `store/connectors/spotify/manifest.json` (1.1.0, Aktionen `resume`, `play_playlist`, `play`) und `store/connectors/music/manifest.json` (1.1.0). Beide haben `minAppVersionCode` 123.

**Beobachtung von Elisa:** Statt Spotify steuert Aether **YouTube Music** an. Das passt zur alten Musik-Aktion `play_search`: Sie schickt `MEDIA_PLAY_FROM_SEARCH` ohne Paket, wenn „Bevorzugte Musik-App“ leer ist, und Android nimmt dann die Standard-App, hier YouTube Music. Der neue Builtin `media.play_search` bevorzugt Spotify, wenn es installiert ist. Er greift aber erst, wenn das neue Musik-Manifest (1.1.0) auf dem Gerät aktiv ist. Schneller Workaround: In der App beim Konnektor „Musik-Player“ die bevorzugte App auf Spotify stellen.

Wahrscheinliche Ursachen, bitte prüfen:
- **Die neuen Manifeste sind noch nicht auf dem Standard-Branch.** Die App lädt online den alten Store-Index (Spotify 1.0.0, Musik 1.0.0). Bei der alten Musik-Aktion `play_search` öffnet ein Intent nur die App. Prüfen, welche Manifest-Version auf dem Gerät installiert ist: Konnektoren-Store in der App, oder `ConnectorRepository`.
- „Spotify“ allein trifft vielleicht den App-Starter-Konnektor („öffne/starte Spotify“) statt `aether.spotify/resume`. Bei gleicher Trefferquote entscheidet im CommandMatcher (`core/connectors/CommandMatcher.kt`) die Zahl der festen Wörter.
- `MediaSessionManager.getActiveSessions()` braucht den Benachrichtigungszugriff („Läuft gerade“ / `MediaListenerService`). Ohne ihn gibt es keine Sitzung, dann läuft alles über den Intent. Spotify öffnet sich dabei womöglich nur und spielt nicht. Fallback prüfen, z. B. `spotify:search:<query>` mit anschließendem Play-Medienknopf, oder Elisa um den Zugriff bitten.
- Matcher-Tests stehen in `core/src/test/.../FeatureNineTest.kt` (`newConnectorsMatchWithoutClashes`).

**Noch eine Beobachtung von Elisa:** „Spiele das Lied Nie mehr“ (oder andere Titel) → Aether antwortet „Das kann ich leider noch nicht“.
Dieser Text kommt aus `AssistantViewModel.answerWithAi()`: Die KI hat einen Befehl erzeugt, aber `handleConnectorCommand()` hat keinen passenden Konnektor gefunden. Wahrscheinlich ist der Musik-/Spotify-Konnektor nach der Neuinstallation auf dem A13 nicht installiert oder nicht aktiviert, oder die alte Version läuft noch.
Ergänzt sind schon Sätze wie „Spiele das Lied/den Song/das Album X“, mit Test. Bitte prüfen, ob Musik-Player und Spotify-Konnektor nach einer frischen Installation aktiv sind. Ist ein passender Konnektor nur aus, soll Aether anbieten, ihn zu aktivieren, statt „kann ich nicht“ zu sagen.

### 6.3 Eigenes Wake-Word-Modell trainieren (Elisa hat „Weg 1“ gewählt)
Problem: Der Offline-Spotter nutzt das englische Modell `sherpa-onnx-kws-zipformer-gigaspeech-3.3M`. „Aether“ wird über ~10 geratene BPE-Schreibweisen angenähert (`kwsKeywords` in `app/build.gradle.kts`), deshalb ist die Erkennung schlecht. Aktuell sind Aether, Hey Aether, Jarvis und Computer in den Einstellungen wählbar. Es löst nur das gewählte Wort aus (`KeywordSpotterEngine.awaitKeyword(accept=…)`).

Plan:
- Ein eigenes kleines Wake-Word-Modell trainieren, z. B. mit **openWakeWord** (Apache-2.0):
  - Viele synthetische Beispiele (TTS, z. B. Piper mit deutschen und englischen Stimmen, verschiedene Aussprachen) plus Negativ-Sprache.
  - Daraus entsteht ein ONNX-Modell, das auf dem Gerät mit onnxruntime läuft. Alternativ das Training von sherpa-onnx / icefall verwenden.
- Einbau als weitere Engine neben `KeywordSpotterEngine`, z. B. `CustomWakeWordEngine`. Gleiche Schnittstelle `awaitKeyword(sensitivity, accept)`, 16 kHz Mono, 80–100-ms-Blöcke. Das Modell als Asset oder über Gradle-Download einbinden. Die Empfindlichkeit (1–5) auf den Schwellwert abbilden.
- **Welches Wort trainiert wird, ist noch offen.** Elisa fragen: Aether, Jarvis, Computer oder ein anderes. Ohne Antwort mit „Aether“ anfangen. Es ist ihr App-Name und hat am meisten Nutzen.
- Danach am A13 testen: Trefferquote auf verschiedene Abstände und Fehlauslöser beim normalen Reden und bei laufendem Fernseher.

### 6.4 Weitere offene Punkte
- PR von `fix/regex-closing-brace-crash` → `ccr-49447db3-wkhic5` erstellen. Elisa macht das selbst über die GitHub-Seite, weil kein `gh` installiert ist. Erst danach sieht der Online-Store die neuen Manifeste.
- Eine Cloud-Sprachansage zum Spotify-Status ist nicht nötig, solange die lokale Ansage klappt.
- Im Hochformat sind andere Screens (Haushalt, Einstellungen) noch mehrspaltig und am Handy eng.
- A56 / Android 17: Warnung zur 16-KB-Page-Size. Native Bibliotheken (llama.cpp, sherpa-onnx, MediaPipe) mit 16-KB-Alignment bauen bzw. aktualisieren.
- Mit Elisa noch klären: Bei jedem Push erstellt die CI ein öffentliches Release, das per Auto-Update bei allen landet. Eventuell Releases nur noch vom Standard-Branch bauen.

## 7. Bereits gelöst (zur Einordnung)

1. **Absturz bei jedem Skill-Aufruf (v0.9.17):** Ursache war `PatternSyntaxException` in `core/connectors/Templates.kt`. Die Regex `\{…\}` hatte ein unescaptes `}`, das ICU auf Android ablehnt. Gefixt dort und an zwei weiteren Stellen (`AssistantViewModel`, `StoreScreen`).
2. Text auf der Startseite war schwarz auf schwarz: Im Theme fehlte `LocalContentColor`.
3. Hochformat für den Mobil-Modus (`LandscapeOnly(allowPortrait)`, `MainActivity` setzt die Orientierung).
4. Kamera nimmt immer die Frontkamera.
5. Spracherkennung: Online wird Googles Server-Erkennung genutzt, offline nur ohne Netz oder im Lokal-Modus. Dazu längere Pausen-Toleranz.
