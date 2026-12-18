# TV Remote – Fernbedienung für Android TV / Google TV

Eine Android-App, die Android-TV- und Google-TV-Geräte (Fernseher, Chromecast mit Google TV, Nvidia Shield, …) wie eine Fernbedienung steuert.

Die App nutzt das **Android TV Remote Protocol v2**, also dasselbe Protokoll wie die offizielle Google-TV-App. Am Fernseher muss dafür **weder der Entwicklermodus noch ADB** eingeschaltet werden.

| Fernbedienung | Dunkles Design | Geräteliste |
|---|---|---|
| ![Fernbedienung](docs/remote_connected.png) | ![Touchpad](docs/remote_dark_touchpad.png) | ![Geräte](docs/device_list.png) |

## Funktionen

- **Automatische Suche** nach Fernsehern im WLAN (mDNS `_androidtvremote2._tcp`), alternativ Eingabe der IP-Adresse
- **Kopplung** über den 6-stelligen Code, den der Fernseher anzeigt. Tippfehler erkennt die App sofort.
- **Steuerkreuz** oder **Touchpad** (wischen zum Navigieren, tippen für OK)
- Ein/Aus, Eingang, Einstellungen, Zurück, Home, Menü
- Lautstärke und Kanal. Gedrückt halten wiederholt die Taste.
- Langes Drücken (z. B. OK oder Home) wird als echter Long-Press an den TV gesendet
- Wiedergabe/Pause, Spulen, Titel vor/zurück, Stumm
- Zifferntasten, Farbtasten, Programmführer, Untertitel
- **Texteingabe** in Suchfelder auf dem Fernseher
- **App-Verknüpfungen** (YouTube, Netflix, Prime Video, Disney+, Spotify, Plex) und eigene App-Links
- Anzeige von Lautstärke, aktiver App und Standby-Zustand
- **Lautstärketasten des Handys** steuern die TV-Lautstärke (abschaltbar)
- Automatische Wiederverbindung. Ändert sich die IP-Adresse des Fernsehers, wird sie automatisch übernommen.
- Mehrere Fernseher, umbenennen, entfernen, neu koppeln
- **Live-Tastatur**: jede Eingabe erscheint sofort auf dem Fernseher
- **Apps anordnen**, eigene Verknüpfungen per Paketname
- **Optional ADB** (Netzwerk-Debugging): startet jede App zuverlässig, listet die installierten Apps zum Hinzufügen auf und kann der Eingang-Taste beibringen, welchen Bildschirm sie öffnet
- Helles und dunkles Design, Material You (dynamische Farben ab Android 12)

## Installation

Voraussetzung: Android 8.0 (API 26) oder neuer auf dem Handy.

1. Projekt in Android Studio öffnen und auf **Run** klicken, oder per Kommandozeile bauen:
   ```bash
   ./gradlew assembleDebug
   # APK: app/build/outputs/apk/debug/app-debug.apk
   ```
2. Handy und Fernseher ins **selbe WLAN** bringen.
3. App öffnen, Fernseher antippen und den Code eingeben, der auf dem TV erscheint.

## Aufbau

```
app/src/main/java/app/tvremote/
├── protocol/        Protokoll in reinem Kotlin (ohne Android-Abhängigkeiten, auf der JVM getestet)
│   ├── Proto.kt            minimaler Protobuf-Codec + Längen-Framing
│   ├── ClientIdentity.kt   selbstsigniertes Client-Zertifikat, TLS, Zertifikats-Pinning
│   ├── Pairing.kt          Kopplung (Port 6467), Berechnung des Kopplungs-Geheimnisses
│   ├── RemoteProtocol.kt   Nachrichten und Tastencodes (Port 6466)
│   └── RemoteClient.kt     Verbindung, Ping, Zustand, Wiederverbindung
├── discovery/       mDNS-Suche (NsdManager)
├── data/            gespeicherte Geräte, App-Verknüpfungen, Client-Zertifikat
├── ui/              Jetpack Compose (Geräteliste, Fernbedienung, Dialoge)
└── MainViewModel.kt
```

### So funktioniert das Protokoll

1. Die App erzeugt einmalig ein RSA-Schlüsselpaar mit selbstsigniertem Zertifikat. Es verlässt das Gerät nicht und ist vom Backup ausgeschlossen.
2. **Kopplung (TLS, Port 6467):** Nach dem Austausch der Konfiguration zeigt der TV einen Hex-Code. Das Geheimnis ist `SHA-256(Client-Modulus, Client-Exponent, Server-Modulus, Server-Exponent, Code[2..6])`. Das erste Byte des Hashs muss den ersten beiden Zeichen des Codes entsprechen. Weil beide Schlüssel einfließen, ist die Kopplung gegen Man-in-the-Middle-Angriffe geschützt.
3. **Fernbedienung (TLS, Port 6466):** Der TV akzeptiert nur das gekoppelte Zertifikat. Der Fingerabdruck des TV-Zertifikats wird bei der ersten Verbindung gespeichert (Trust on First Use). Ändert er sich, warnt die App.
4. Alle Nachrichten sind Protobuf mit Varint-Längenpräfix: Tasten (`RemoteKeyInject`), App-Links, Texteingabe, Ping/Pong sowie Statusmeldungen des TVs.

## Tests

```bash
./gradlew testDebugUnitTest
```

Neben Unit-Tests für Protobuf, Zertifikat und Kopplungs-Geheimnis gibt es **End-to-End-Tests gegen einen simulierten Fernseher** (`FakeTv`). Der simulierte TV spricht beide Protokollkanäle mit echtem TLS und Client-Zertifikat. Geprüft werden:
Kopplung, Tippfehler im Code, vom TV abgelehnter Code, Verbindung mit Konfiguration/Ping/Statusmeldungen, Tasten in korrekter Reihenfolge (inkl. Long-Press), App-Links, Erkennung „Kopplung nötig“, geändertes TV-Zertifikat und nicht erreichbarer TV.

## Hinweise

- Unterstützt werden Geräte mit **Android TV / Google TV**. Fernseher mit anderen Systemen (z. B. Tizen, webOS) sprechen dieses Protokoll nicht.
- Ist der Fernseher ganz ausgeschaltet (nicht im Standby), kann ihn die App nicht erreichen. Bei vielen Geräten hilft die Einstellung „Netzwerk im Standby“ bzw. „Schnellstart“.
- Die Texteingabe funktioniert nur, wenn auf dem TV ein Textfeld ausgewählt ist.
