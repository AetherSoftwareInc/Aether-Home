# Aether Studio

Windows-App zum Gestalten und Verwalten von Aether Home im lokalen WLAN.

## Starten

Den kompletten Ordner aus der ZIP entpacken und Aether-Studio.exe öffnen. Studio nutzt Microsoft Edge oder Google Chrome für sein eigenes App-Fenster. Im Quellcode startet die App mit Python 3.11 oder neuer nach Installation von requirements.txt über python studio.py. build.ps1 erstellt die portable Windows-Version.

## Home verbinden

Das Home-Kompatibilitätsupdate mit dem Merkmal studio1 installieren. In Home unter Geräte & Fast Drop die Kopplung aktivieren und Geräteverwaltung erlauben. In Studio Gerät verbinden wählen und IP, Port sowie Kopplungscode von Home eingeben oder das Gerät per WLAN-Suche auswählen. Die Kopplung wird im Windows-Schlüsselspeicher verschlüsselt auf diesem PC hinterlegt.

## Gestalten

Theme-Elemente ziehen und rechts Position, Größe, Farben und Aktion einstellen. Hintergründe unterstützen Vollfarbe, eigene Verläufe aus zwei bis sechs Farben, JPG, PNG und lautlose MP4 bis 12 MB. Die Vorschau auf dem Gerät läuft 60 Sekunden. Theme übernehmen speichert das Design dauerhaft. Home-Standarddesign kann unter Gerät & Dateien wiederhergestellt werden. Projekte einschließlich ihrer Hintergründe lassen sich als JSON exportieren und importieren.

Der Routineneditor nutzt dieselben Routinen wie Home. Änderungen werden erst mit Routine übertragen auf dem Gerät gespeichert. Auf Gerät auslösen startet die dort gespeicherte Routine.

## Eigene Skills und Community

Der Skill-Editor erstellt deklarative Home-Skills mit bestehenden Aktionen oder HTTP-Schnittstellen. Das Manifest kann zusätzlich im JSON-Editor bearbeitet werden. Eigene IDs beginnen mit custom. Geheime Werte werden auf Home unter dem installierten Skill eingerichtet und gehören nicht in öffentliche Manifeste.

Vor der Community-Einreichung prüft Studio Struktur, Aktionen, Hosts und mögliche Zugangsdaten. Zur Community-Prüfung einreichen öffnet einen GitHub-Issue-Entwurf. Der Autor kontrolliert und bestätigt dort die Übermittlung. Die Einreichung wird erst nach manueller Freigabe und Aufnahme unter store/connectors in den Katalog veröffentlicht. Der Pull-Request-Workflow prüft Community-Manifeste erneut. Eine statische Prüfung kann das Verhalten einer externen API nicht garantieren.

Community-Skills tragen in Home den Hinweis „ACHTUNG: Diese Skills stammen nicht von Aether. Aether übernimmt keine Haftung.“

## Daten

Projekte und verschlüsselte Kopplungen liegen unter %LOCALAPPDATA%\AetherStudio. Themes auf Home liegen im privaten App-Speicher. Fotos und Dateien lassen sich aus dem Home-Fast-Drop-Posteingang auf dem PC ansehen beziehungsweise speichern.
