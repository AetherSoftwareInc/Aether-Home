# USB-Drehregler für Aether Studio

Der Prototyp verwendet ein Arduino-kompatibles Board mit USB, einen Drehencoder mit Taster und optional acht LEDs mit je 1 kΩ Vorwiderstand. Die acht LEDs bilden eine Fortschrittsanzeige für den Fokusmodus. Die Frontplatte ist als OpenSCAD-Datei enthalten. Die Maße vor dem Druck mit dem eigenen Encoder und der Befestigung abgleichen.

| Anschluss am Board | Teil |
| --- | --- |
| D2 und D3 | Drehsignale des Encoders |
| A0 | Taster am Encoder |
| GND | Gemeinsamer Kontakt des Encoders und Rückleiter der LEDs |
| D4 bis D11 | Je eine LED über einen eigenen Vorwiderstand |

Die Firmware nutzt interne Pullups. Der Encoder und der Taster schalten gegen GND. Zuerst die Firmware laden und dann den Regler über USB anschließen. In Aether Studio den Zielraum über sein Home-Gerät auswählen, unter **Räume & Aufträge** den USB-Anschluss wählen und einen Befehl für den Tastendruck eintragen. Drehen und Drücken senden Befehle an dieses Gerät. Die Fortschrittsanzeige übernimmt den Fokus-Zustand von Home.

Die Firmware sendet zeilenweise VOL+, VOL- oder PRESS über USB-Seriell mit 115200 Baud. Studio liefert FOCUS gefolgt von einem Prozentwert zurück. Der Prototyp ist noch am physischen Aufbau zu prüfen.
