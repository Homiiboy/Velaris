# Velaris

<p align="center">
  <img src="assets/logos/VelarisWordmark.svg" alt="Velaris – Cinema" width="480" />
</p>

**Dein Streaming. Deine Welt.**

Velaris ist eine plattformübergreifende Medienplattform mit Jellyfin-Clients für Fernseher, Smartphone und Browser sowie einem eigenständigen HDMI-Stick für lokale Offline-Medien.

## Aktueller Stand · 30. Dezember 2026

| Plattform | Version | Technik |
| --- | --- | --- |
| [Android TV / Google TV](apps/tv/README.md) | **6.0.0-alpha.1** | Kotlin / Media3 |
| [Android / iOS](apps/mobile/README.md) | **5.0.0** | React Native / Expo |
| [Web / iPhone-PWA](apps/web/README.md) | **5.0.0** | HTML / CSS / JavaScript |
| [Velaris HDMI Stick](apps/hdmi-stick/README.md) | **1.0.0** | Linux / Python / Tkinter / mpv |

Die Versionen bezeichnen den aktuellen Quellcode. Builds, Deployment und Geräteabnahme sind separate Schritte. Die zuletzt bestätigte Web/PWA-Stable-Basis ist [3.0.0](apps/web/RELEASE_3.0.0.md).

## Velaris 5.0 – Cinema

Die exakt abgenommene interaktive Designreferenz liegt unter [design-lab/5.0](design-lab/5.0/README.md) (lokal `python -m http.server 8080 -d design-lab/5.0`). Das Produktiv-UI nutzt dieselben fünf semantischen Farbpaletten aus [brand.json](packages/velaris-design/brand.json): **Velaris Polar (Standard)**, Netflix, Prime Video, Paramount+ und HBO Max. Die Streamingdienst-Namen bezeichnen ausschließlich angelehnte Farbpaletten; die Oberfläche und Medienintegration sind eigenständig.

- **Web/PWA:** Cinema-Oberfläche mit Desktop-Seitenleiste, Navigationssymbolen, persönlicher Begrüßung und dem Bereich „Dein nächster Titel“ inklusive Fortschritt und Play-/Fortsetzen-Aktion. Touch-Ansicht mit Bottom-Navigation; Designwahl (◉ in der Kopfzeile oder Startseite anpassen).
- **Smartphone:** Profil → Darstellung; dynamische Farben für bestehende Screens und Speichern auf dem Gerät.
- **Android TV:** Einstellungen → Darstellung; D-Pad-fähige Designwahl, bunter Schriftzug und gemeinsame Farbwerte.
- Optionale Akzentfarben und OLED-Modus; die gewählte Palette ist gerätebezogen. Profile, Jellyfin-Zugriffe, Cast und Player bleiben bestehen.
- Der vollständige Design-Lab-Prototyp bleibt separat; bestehende Produktionsscreens wurden mit den Farb-, Karten-, Typografie- und Navigationsprinzipien angepasst, nicht durch Demodaten ersetzt.

`node scripts/check-palettes.cjs` prüft die Farbwerte gegen den abgenommenen Prototyp, Kontrast, Auswahl-Persistenz und Deployment-Dateien. Die nativen Builds und die Geräteabnahme erfolgen separat.

## Velaris 5.1 – Performance Engine (TV Alpha 3)

Die TV-Entwicklungsstufen ersetzen den vollständigen Neuaufbau der Startseite durch priorisierte, unabhängige Reihen, begrenzt das Laden von Bildern auf den sichtbaren und nahen Bereich und verwendet einen sitzungsgebundenen Kurzzeitcache. Alpha 2 ergänzt native horizontal recycelte Karten, vertikale Viewport-Slots für Reihen, Bibliotheks- und Episodenansichten sowie einen auf 2 MiB begrenzten Direct-Play-Startpuffer. Alpha 3 ergänzt eine fokussierbare TV-Laufleiste mit 1-Sekunden-Schritten und einheitliche 15-Sekunden-Sprünge. Die bestehende Cinema-Oberfläche und die Kapitel-/Skip-Logik bleiben erhalten. [Technische Beschreibung und Geräte-Messplan](apps/tv/PERFORMANCE.md). Web/PWA, Smartphone und HDMI-Stick bleiben in dieser Stufe unverändert.

## TV – Navigation und Wiedergabe seit 5.0.2

- Die Kategorienavigation zeigt vollständige Schaltflächen und unterstützt die Fernbedienung mit eigenen Seitenpfeilen.
- Filme, Serien, Anime und Anime Filme bieten eine kompakte Glass-Genre-Auswahl.
- Serien und Filme trennen die erkannten Anime-, Cartoon- und Animationsbibliotheken. Cartoons schließen Anime aus, Animation schließt zusätzlich Cartoons aus. Explizite Genre-Tags ergänzen die Zuordnung.
- Der Player zeigt separate Aktionen für erkannte Rückblicke und Intros. Bei einer Vorschau oder einem Abspann in der zweiten Folgenhälfte erscheint „Nächste Folge“ direkt am Segmentanfang. Ohne passende Segmente erscheint die kompakte, transparente Aktion in der letzten Minute (maximal 10 % der Laufzeit); der Autoplay-Countdown bleibt auf die letzten zehn Sekunden begrenzt. Segmenterkennung basiert auf Jellyfin-Metadaten. Benannte Mid-/Post-Credit-Kapitel der abgespielten Medienfassung ermöglichen gezielte Sprünge; bekannte Bonus-Szenen werden vor automatischen Sprüngen geschützt. Filmabspänne ohne eindeutige Kapitel werden nicht automatisch übersprungen.
- Zurück aus dem Player öffnet die zugehörige Detailseite. Beim Zurückgehen von dort bleiben Kategorie, Poster-Fokus und Scrollposition erhalten, auch bei Anime Filmen, Cartoons und Animation.
- Zurück auf der Startseite beendet die TV-App.
- Bei einer Neuinstallation ist `http://192.168.254.74:8097` als Jellyfin-Adresse vorausgefüllt. Gespeicherte Adressen bleiben bei Updates erhalten.

Die Kategoriezuordnung hängt von Bibliotheksnamen und Genre-Tags in Jellyfin ab. Die praktische Prüfung der Navigation und des Cinema-Designs am Fernseher steht aus. Die [TV-Anleitung](apps/tv/README.md) enthält Build- und ADB-Befehle.

## Plattformübergreifend – Cinematic Intro & Cast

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

Sperrbildschirmsteuerung und Hintergrundausführung hängen von Betriebssystem, Browser und Cast-Sitzung ab. Insbesondere iOS-PWA kann die Mediensteuerung ohne lokale Wiedergabe einschränken. Die aktuelle Web/PWA-Bridge enthält zudem die Synchronisationskorrekturen für Pause, Fortsetzen und Wiederverbinden sowie eine Wiederverbindungsfrist von bis zu 90 Sekunden bei Transportabbrüchen. Die Geräteabnahme bleibt offen.

### Einheitliche Profile und Design

Jellyfin ist die zentrale Quelle für Profilbilder pro Benutzerkonto. Web/PWA, Smartphone und TV können das Serverbild verwenden und ändern. Lokale Bilder bleiben als Fallback erhalten; Anzeigename und Theme bleiben gerätespezifisch. Der HDMI Stick verwendet ausschließlich lokale Offline-Profile.

## Funktionen

- Jellyfin-Anmeldung, Profilauswahl, synchronisierte Favoriten und Wiedergabefortschritt.
- Cineastische Startseite mit Hero, Weiterschauen, Empfehlungen und Top 10.
- Filme, Serien, Anime, Anime Filme, Animation, Cartoons und Sammlungen.
- Detailansichten, Suche, Staffel- und Episodenauswahl.
- Global Clean Minimal: transparente, randlose Aktionen in Web/PWA, Smartphone und TV; sichtbarer Tastatur-/D-Pad-Fokus.
- Clean-Minimal-Player mit weißen, randlosen Bedienelementen, sekundengenauer Laufleiste und 15-Sekunden-Sprüngen auf TV, Audio- und Untertitelauswahl.
- Intro-/Abspann-Skip und automatische nächste Folge, soweit von Server und Client unterstützt.
- Chromecast auf Web/PWA und Smartphone; AirPlay auf nativen iOS-Geräten.
- Native Smartphone-Downloads für die Offline-Nutzung.

Die TV-App lädt den Katalog paginiert und bietet Live-Suchvorschläge ab drei Zeichen.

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
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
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
| `assets` | Cinema-Wortmarke, App-Icon und Avatare |
| `scripts` | Asset-Synchronisation und Konsistenztests |
| `docs` | Technische Dokumentation |
| `services` | Ergänzende Dienste und experimentelle Integrationen |
| `zimaos` | ZimaOS-App-Definition |

Smartphone/PWA nutzen touchgerechte Navigation mit Bottom-Tabs, der Desktop die Cinema-Seitenleiste und Android TV eine D-Pad-fähige horizontale Kategorienavigation. Die Clients teilen [Designregeln](packages/velaris-design/brand.json), aber keine gemeinsame UI-Runtime. Für die vernetzten Clients bleibt Jellyfin die zentrale Quelle für Benutzer, Medien und Fortschritt. Der HDMI Stick speichert Profile und Fortschritt lokal.

## Validierung

[GitHub Actions](https://github.com/Homiiboy/Velaris/actions) prüft Web, Cast, plattformübergreifende Konsistenz und native Android-Builds. Bestätigte CI-Ergebnisse des Cinema-Stands vom 28. Dezember 2026:

| Prüfung | Ergebnis |
| --- | --- |
| [Web CI](https://github.com/Homiiboy/Velaris/actions/runs/52328035601) | Erfolgreich, inklusive der aktualisierten Web-Startseite |
| [Cast Software Checks](https://github.com/Homiiboy/Velaris/actions/runs/52328035767) | Erfolgreich |
| [Unified Validation](https://github.com/Homiiboy/Velaris/actions/runs/52327321446) | Erfolgreich |
| [Android TV CI](https://github.com/Homiiboy/Velaris/actions/runs/52327321334) | Erfolgreich |
| [Android Native Validation](https://github.com/Homiiboy/Velaris/actions/runs/52327321284) und [Build Validation](https://github.com/Homiiboy/Velaris/actions/runs/52327321276) | Erfolgreich |

Die aufgeführten Ergebnisse beziehen sich auf die Cinema-Integration und das darauf folgende Web-Home-Update. Sie ersetzen weder Deployment noch Geräteabnahme, insbesondere nicht auf Android TV, iPhone, Chromecast und HDMI-Stick.

## Branding

Die neue [Cinema-Wortmarke](assets/logos/VelarisWordmark.svg) verwendet den bunten Velaris-Schriftzug aus dem Designsystem 5.0. Die quadratische [App-Icon-Datei](assets/logos/VelarisIcon.png) bleibt für Launcher, PWA-Favicons, ZimaOS-App-Kacheln und bestehende Clients erhalten. Die zentralen Farbwerte stehen in [brand.json](packages/velaris-design/brand.json).

## Hinweise

- App-IDs: `com.novarion.velaristv` (TV), `at.velaris.app` (Smartphone).
- Updates nativer Apps benötigen dieselbe Signatur; EAS verwaltet Buildnummern remote.
- HTTPS und korrekte Jellyfin-Zugriffsrechte sind insbesondere für Web/PWA erforderlich. Keine Zugangsdaten ins Repository einchecken.
- Experimentelle YouTube-/Serverintegrationen sind keine Voraussetzung für die Kernfunktionen.

Ältere Entwicklungsphasen bleiben in der Git-Historie und unter [docs](docs) nachvollziehbar.


## Velaris Glass Design System

Gemeinsame Designregeln für TV, Web, iPhone-PWA, Smartphone und HDMI-Stick. Die Player-Steuerung verwendet den eigenen Clean-Minimal-Stil, einschließlich Play/Pause, ±15 Sekunden (TV) bzw. plattformspezifischen Sprüngen, Cast, Audio, Untertitel, Vollbild, Intro-Skip und nächste Folge.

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
