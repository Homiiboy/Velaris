# Velaris

<p align="center">
  <img src="assets/logos/NewAppIcon.png" alt="Velaris Logo" width="160" />
  &nbsp;&nbsp;&nbsp;
  <img src="assets/banners/VelarisBannerTV.png" alt="Velaris TV Banner" width="320" />
</p>

Velaris ist ein plattformübergreifender Streaming-Client für den eigenen Jellyfin-Server – mit einer einheitlichen, cineastischen Oberfläche für Fernseher, Smartphone und Browser.

## Versionen

| Plattform | Version | Technik |
| --- | --- | --- |
| [Android TV / Google TV](apps/tv/README.md) | **4.0.0** | Kotlin / Media3 |
| [Android / iOS](apps/mobile/README.md) | **4.0.0** | React Native / Expo |
| [Web / iPhone-PWA](apps/web/README.md) | **4.0.0** | HTML / CSS / JavaScript |

Die Versionen bezeichnen den aktuellen Quellcode. Builds, Deployment und Geräteabnahme sind separate Schritte. Die zuletzt bestätigte Web/PWA-Stable-Basis ist [3.0.0](apps/web/RELEASE_3.0.0.md).

## Velaris 4.0.0 – Unified Profiles

Jellyfin ist die zentrale Quelle für das Profilbild pro Benutzerkonto. Web/PWA laden und ändern das Bild im Profileditor; Smartphone lädt das Serverbild und kann eigene Fotos oder Velaris-Avatare hochladen; TV lädt das Serverbild in der Profilauswahl und kann integrierte Avatare hochladen. Bestehende lokale Bilder bleiben als Fallback erhalten, solange kein Serverbild vorhanden ist. Eine automatische Migration lokaler Bilder erfolgt nicht, damit vorhandene Serverbilder nicht überschrieben werden. Anzeigename und Theme bleiben gerätespezifisch.

Weitere Änderungen: Global Clean Minimal, mobile PWA-Kategorien nur über die untere Navigation, Chromecast-Thread-Recovery und aktualisierter PWA-Cache. 4.0.0 ist der Quellcode-Stand; Build-, Geräte- und Synchronisationstests stehen aus. Die Portable-Version ist nicht Teil dieses verifizierten Updates.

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

**TV 4.0.0:** vollständiger paginierter Katalog, Live-Suchvorschläge ab drei Zeichen und Rückkehr zur vorherigen Kategorie nach der Wiedergabe.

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

## Projektstruktur

| Ordner | Inhalt |
| --- | --- |
| `apps/tv` | Native TV-App |
| `apps/mobile` | Native Smartphone-App |
| `apps/web` | Web/PWA und Cast Bridge |
| `packages/velaris-design` | Gemeinsames Designsystem |
| `assets` | Logos, Banner und Avatare |
| `scripts` | Asset-Synchronisation und Konsistenztests |
| `docs` | Technische Dokumentation |
| `services` | Ergänzende Dienste und experimentelle Integrationen |
| `zimaos` | ZimaOS-App-Definition |

Smartphone/PWA nutzen touchgerechte Navigation; TV/Desktop eine horizontale Kategorienavigation. Die Clients teilen [Designregeln](packages/velaris-design/brand.json), aber keine gemeinsame UI-Runtime. Jellyfin bleibt die zentrale Quelle für Benutzer, Medien und Fortschritt.

## Hinweise

- App-IDs: `com.novarion.velaristv` (TV), `at.velaris.app` (Smartphone).
- Updates nativer Apps benötigen dieselbe Signatur; EAS verwaltet Buildnummern remote.
- HTTPS und korrekte Jellyfin-Zugriffsrechte sind insbesondere für Web/PWA erforderlich. Keine Zugangsdaten ins Repository einchecken.
- Experimentelle YouTube-/Serverintegrationen sind keine Voraussetzung für die Kernfunktionen.

Ältere Entwicklungsphasen bleiben in der Git-Historie und unter [docs](docs) nachvollziehbar.
