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
| [Android TV / Google TV](apps/tv/README.md) | **2.2.2** | Kotlin / Media3 |
| [Android / iOS](apps/mobile/README.md) | **2.2.2** | React Native / Expo |
| [Web / iPhone-PWA](apps/web/README.md) | **3.0.1** | HTML / CSS / JavaScript |

Die Versionen bezeichnen den aktuellen Quellcode. Builds, Deployment und Geräteabnahme sind separate Schritte. Die zuletzt bestätigte Web/PWA-Stable-Basis ist [3.0.0](apps/web/RELEASE_3.0.0.md).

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

**TV 2.2.2:** vollständiger paginierter Katalog, Live-Suchvorschläge ab drei Zeichen und Rückkehr zur vorherigen Kategorie nach der Wiedergabe.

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
