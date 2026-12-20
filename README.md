# Velaris

<p align="center">
  <img src="assets/logos/VelarisIcon.png" alt="Velaris Logo" width="160" />
  &nbsp;&nbsp;&nbsp;
</p>

**Dein Streaming. Deine Welt.**

Velaris ist eine plattformübergreifende Medienplattform mit Jellyfin-Clients für Fernseher, Smartphone und Browser sowie einem eigenständigen HDMI-Stick für lokale Offline-Medien.

## Versionen

| Plattform | Version | Technik |
| --- | --- | --- |
| [Android TV / Google TV](apps/tv/README.md) | **4.6.4** | Kotlin / Media3 |
| [Android / iOS](apps/mobile/README.md) | **4.5.0** | React Native / Expo |
| [Web / iPhone-PWA](apps/web/README.md) | **4.5.0** | HTML / CSS / JavaScript |
| [Velaris HDMI Stick](apps/hdmi-stick/README.md) | **1.0.0** | Linux / Python / Tkinter / mpv |

Die Versionen bezeichnen den aktuellen Quellcode. Builds, Deployment und Geräteabnahme sind separate Schritte. Die zuletzt bestätigte Web/PWA-Stable-Basis ist [3.0.0](apps/web/RELEASE_3.0.0.md).

## Velaris 4.5.0 – Cinematic Intro & Cast

### Cinematic Startup Intro

Identisches Intro für TV, Smartphone, Web und iPhone-PWA: ein schlichtes V auf schwarzem Hintergrund, fließender Farbwechsel zu Velaris-Lila, Schriftzug und Slogan. Der eigens synthetisierte Signature Sound wird lokal erzeugt.

| Zeit | Animation |
| --- | --- |
| 0,00–0,85 s | Buntes V erscheint |
| 0,85–1,85 s | Farbwechsel zu Lila |
| 1,55–2,20 s | VELARIS-Schriftzug |
| 2,00–2,55 s | Dein Streaming. Deine Welt. |
| 2,55–3,00 s | Vollständiges Logo |

Das Intro überlagert den App-Start, während die Oberfläche bereits vorbereitet wird. Browser und iOS-PWA können automatischen Ton blockieren; die Animation bleibt unabhängig davon nutzbar. Die native Wiedergabe und das exakte Timing auf den Zielgeräten müssen noch geprüft werden. Der Cast Receiver und HDMI Stick verwenden noch nicht das neue Intro.

### Chromecast und Wiedergabefortschritt

- Eigener registrierter Velaris Cast Receiver mit persistentem Standby-Modus.
- Metadaten für Filme und Episoden inklusive Vorschaubild, Titel, Staffel und Folge.
- Mediensteuerung mit Pause, Fortsetzen und Positionswechsel über unterstützte Systemoberflächen.
- Serverseitige Fortschrittsmeldungen der Cast Bridge an Jellyfin, unabhängig vom geöffneten Browser-Player.
- Zentrale native Smartphone-Fortschrittsverwaltung und automatische Aktualisierung der Web-Weiterschauen-Reihe.

Sperrbildschirmsteuerung und Hintergrundausführung hängen von Betriebssystem, Browser und Cast-Sitzung ab. Insbesondere iOS-PWA kann die Mediensteuerung ohne lokale Wiedergabe einschränken. Geräteabnahme und erneute CI für 4.5.0 stehen aus.

### Einheitliche Profile und Design

Jellyfin ist die zentrale Quelle für Profilbilder pro Benutzerkonto. Web/PWA, Smartphone und TV können das Serverbild verwenden und ändern. Lokale Bilder bleiben als Fallback erhalten; Anzeigename und Theme bleiben gerätespezifisch. Der HDMI Stick verwendet ausschließlich lokale Offline-Profile.

## Funktionen

- Jellyfin-Anmeldung, Profilauswahl, synchronisierte Favoriten und Wiedergabefortschritt.
- Cineastische Startseite mit Hero, Weiterschauen, Empfehlungen und Top 10.
- Filme, Serien, Anime, Anime Filme, Animation, Cartoons und Sammlungen.
- Detailansichten, Suche, Staffel- und Episodenauswahl.
- Global Clean Minimal: transparente, randlose Aktionen in Web/PWA, Smartphone und TV; sichtbarer Tastatur-/D-Pad-Fokus.
- Clean-Minimal-Player mit weißen, randlosen Bedienelementen, 10-Sekunden-Sprüngen, Audio- und Untertitelauswahl.
- Intro-/Abspann-Skip und automatische nächste Folge, soweit von Server und Client unterstützt.
- Chromecast auf Web/PWA und Smartphone; AirPlay auf nativen iOS-Geräten.
- Native Smartphone-Downloads für die Offline-Nutzung.

**TV 4.5.0:** vollständiger paginierter Katalog, Live-Suchvorschläge ab drei Zeichen und Rückkehr zur vorherigen Kategorie nach der Wiedergabe.

## Velaris HDMI Stick 1.0.0

Eigenständige Linux-Medienoberfläche für Raspberry Pi 4/5 oder kompatible Debian-Mini-PCs mit HDMI-Ausgang. Spielt lokale Filme und Serien von USB-Medien ohne Jellyfin oder Internetverbindung ab.

- TV-orientierte Oberfläche mit Hero, Kategorien, Postern, Suche und Detailseiten.
- Lokale Profile, Favoriten, Verlauf und Wiedergabefortschritt.
- Nativer mpv-Player mit transparenten Bedienelementen, Audio- und Untertitelauswahl.
- USB-Hotplug, lokale NFO-/JSON-Metadaten und optionales HDMI-CEC.
- Velaris-OS-Provisionierung mit Kiosk-Modus, Boot-Logo und Update-/Rollback-Skripten.

Version 1.0.0 bezeichnet den Quellcode-Stand. Ein fertiges OS-Image, Software-Testlauf und physische Hardwareabnahme stehen noch aus. Das zentrale Jellyfin-Profilbildsystem und das neue Startup-Intro sind nicht Bestandteil des Offline-Sticks.

## Installation und Entwicklung

### TV

Debug-APK über [GitHub Actions](https://github.com/Homiiboy/Velaris/actions) beziehen oder lokal mit JDK 17 und Gradle bauen:

```bash
cd apps/tv
gradle :app:lintDebug :app:assembleDebug
```

[TV-Build und ADB-Installation](apps/tv/README.md)

### Smartphone

Node.js 22.13+ und Zugriff auf das Expo-Projekt:

```bash
cd apps/mobile
npm ci
npm run typecheck
npx eas-cli build --platform android --profile preview
```

[iOS-Build, Android und Casting](apps/mobile/README.md)

### Web und PWA

Auf dem Server aus dem Repository:

```bash
cd apps/web
docker compose up -d --build
```

[Docker, Tailscale, PWA und Cast Bridge](apps/web/README.md) · [ZimaOS-App-Verwaltung](zimaos/README.md)

### HDMI Stick

Auf einem Debian-basierten Linux-System mit grafischer Sitzung:

```bash
cd apps/hdmi-stick
bash install.sh
~/.local/bin/velaris-hdmi
```

[Stick-Installation, Velaris OS und Testplan](apps/hdmi-stick/README.md)

## Velaris Cast Receiver

Der eigene Google Cast Web Receiver zeigt Velaris-Branding im Standby und Wiedergabeinformationen während des Streams. Er wird separat von den Sender-Apps bereitgestellt.

- Application ID: `8D3B0BB9`.
- HTTPS-Hosting: [Firebase Hosting](https://velaris-cast-reciever.web.app/).
- Google Cast Developer Console: Anwendung noch nicht öffentlich veröffentlicht; autorisierte Testgeräte können den Receiver verwenden.
- Chromecast und PEAQ Google TV wurden für Tests registriert. Die praktische Abnahme bleibt ausstehend.
- Das neue dreisekündige Startup-Intro ist noch nicht Teil des Receivers.

[Receiver-Dokumentation](apps/cast-receiver/README.md)

## Projektstruktur

| Ordner | Inhalt |
| --- | --- |
| `apps/tv` | Native TV-App |
| `apps/mobile` | Native Smartphone-App |
| `apps/web` | Web/PWA und Cast Bridge |
| `apps/cast-receiver` | Experimenteller Google Cast Web Receiver |
| `apps/hdmi-stick` | Eigenständiger HDMI-Stick und Velaris-OS-Provisionierung |
| `packages/velaris-design` | Gemeinsames Designsystem |
| `assets` | Logo und Avatare |
| `scripts` | Asset-Synchronisation und Konsistenztests |
| `docs` | Technische Dokumentation |
| `services` | Ergänzende Dienste und experimentelle Integrationen |
| `zimaos` | ZimaOS-App-Definition |

Smartphone/PWA nutzen touchgerechte Navigation; TV/Desktop eine horizontale Kategorienavigation. Die Clients teilen [Designregeln](packages/velaris-design/brand.json), aber keine gemeinsame UI-Runtime. Für die vernetzten Clients bleibt Jellyfin die zentrale Quelle für Benutzer, Medien und Fortschritt. Der HDMI Stick speichert Profile und Fortschritt lokal.

## Validierung

[GitHub Actions](https://github.com/Homiiboy/Velaris/actions) prüft Web, Cast, plattformübergreifende Konsistenz und native Android-Builds. Die letzte bestätigte grüne Validierung betraf den Stand vor Integration des Startup-Intros. Version 4.5.0 ist der aktuelle Entwicklungsstand, keine bereits hardwarevalidierte Stable-Freigabe.

## Hinweise

- App-IDs: `com.novarion.velaristv` (TV), `at.velaris.app` (Smartphone).
- Updates nativer Apps benötigen dieselbe Signatur; EAS verwaltet Buildnummern remote.
- HTTPS und korrekte Jellyfin-Zugriffsrechte sind insbesondere für Web/PWA erforderlich. Keine Zugangsdaten ins Repository einchecken.
- Experimentelle YouTube-/Serverintegrationen sind keine Voraussetzung für die Kernfunktionen.

Ältere Entwicklungsphasen bleiben in der Git-Historie und unter [docs](docs) nachvollziehbar.


## Velaris Glass Design System

Gemeinsames Design für TV, Web, iPhone-PWA, Smartphone und HDMI-Stick. **Player-Steuerung bleibt unverändert**, einschließlich Play/Pause, ±10 Sekunden, Cast, Audio, Untertitel, Vollbild, Intro-Skip und nächste Folge.

| Element | Design |
| --- | --- |
| Hauptaktion | Glas-Pill mit Theme-Akzent |
| Sekundäraktion | Neutrales transparentes Glas |
| Symbol / Chevron | Runde Glasfläche, helles Symbol |
| Genre / Filter / Tabs | Glas-Pill, aktive Auswahl in Themefarbe |
| Profil / Einstellungen | Neutrales Glas, klare Fokusmarkierung |
| Löschen | Rötliche Glasfläche (Designziel) |
| Schalter | Glas-Regler mit aktivem Theme-Akzent (Designziel) |
| Deaktiviert | Reduzierte Deckkraft |

Design-Tokens: neutraler Verlauf `#ffffff24 → #ffffff06 → #b4b4d321`, Kontur `#ffffff36`, Symbol `#e1e1e7`, Pill-Radius 28, runde Symbole 50 %, weißer Fokusrahmen. Themefarben bleiben dynamisch. Web nutzt CSS, Android native Drawables, Smartphone native Komponenten; Tkinter approximiert Glas durch deckende Flächen und Konturen. Medienposter und Player bleiben eigenständige Oberflächen.

Die Design-Tabelle beschreibt den Zielstandard; vollständige Geräteabnahme und Prüfung aller Sondercontrols stehen aus.

## TV 4.6.0 – Navigation und Folgen-Popup

- Die gemeinsame TV-Navigation zeigt vollständige Kategorien auf jeder Seite. Mit den Pfeilen und der Fernbedienung lassen sich weitere Kategorien aufrufen.
- Fokusflächen der Startseiten-Aktionen erhalten zusätzlichen Platz.
- Filme, Serien, Anime und Anime Filme verwenden einen kompakten Glass-Genre-Auswahldialog.
- Zehn Sekunden vor Folgenende erscheint unten rechts eine kompakte Karte mit Vorschaubild, Folgentitel und bei aktivierter Automatik einem Countdown. Die nächste Folge kann sofort gestartet oder für diese Folge abgewählt werden.

Die Änderungen betreffen die native TV-App. Die übrigen Plattformen behalten ihren bisherigen Stand. Die Sichtprüfung auf einem realen Fernseher steht aus.

### TV 4.6.1 – Trennung von Serien und Anime

Die Serienansicht und ihre Suche verwenden die Jellyfin-Bibliothek „Serien“, sofern sie erkannt wird. Titel aus den Anime-Bibliotheken und Titel mit explizitem Anime-Genre werden aus der Serienansicht entfernt. Die separate Anime-Ansicht bleibt unverändert. Ohne passende Bibliothek greift die Filterung auf die verfügbaren Metadaten und Anime-Bibliotheken zurück.

### TV 4.6.2 – Kategorien und Beenden

Serien und Filme schließen Titel aus den erkannten Anime-, Cartoon- und Animationsbibliotheken aus. Cartoons schließen Anime aus, Animation schließt zusätzlich Cartoons aus. Explizite Genre-Tags ergänzen die Zuordnung. Die Zurück-Taste auf der Startseite beendet die TV-App und entfernt ihren Task.

### TV 4.6.3 – Jellyfin-Standardadresse

Bei einer Neuinstallation wird `http://192.168.254.74:8097` vorausgefüllt. Gespeicherte Serveradressen bleiben bei Updates erhalten.

### TV 4.6.4 – Rücknavigation

Beim Verlassen des Players bleibt die Film- oder Seriendetailseite geöffnet. Zurück von der Detailseite stellt den vorherigen Fokus und die Scrollposition in der Kategorie wieder her, auch für Cartoons, Animation und Anime Filme.
