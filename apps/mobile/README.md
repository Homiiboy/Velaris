# Velaris Smartphone

<p align="center">
  <img src="../../assets/logos/VelarisWordmark.svg" alt="Velaris – Cinema" width="480" />
</p>

Native Jellyfin-App für Android und iOS. **Version 5.0.0** (Android versionCode 15, iOS buildNumber 15 im Quellcode).

## Cinema 5.0

Profil → Darstellung bietet die fünf gemeinsamen Cinema-Paletten, Akzentfarben und OLED-Modus. Die bunte Velaris-Wortmarke bleibt unabhängig von der gewählten Palette. Touch-Navigation und native Player-/Cast-Integration bleiben erhalten.

## Unified Profiles

Profilbilder werden über Jellyfin geladen und eigene Fotos sowie die vier integrierten Avatare zentral gespeichert. Lokale Altbilder dienen als Fallback; keine automatische Migration. Serverrechte und Gerätebuild müssen geprüft werden.

## Funktionen

- Touchgerechte Navigation, Profile, Medienkategorien, Favoriten und Suche.
- Detailseiten, Staffeln, Episoden und Weiterschauen.
- Nativer Vollbildplayer mit Clean-Minimal-Steuerung, 10-Sekunden-Sprüngen, Audio, Untertiteln und Qualitätseinstellungen.
- Intro-/Abspann-Skip, nächste Episode und Picture-in-Picture.
- Chromecast/Google Cast und natives iOS-AirPlay mit randlosen Bedienelementen.
- Lokale Downloads und Jellyfin-Fortschrittssynchronisation.

## Entwicklung

Node.js 22.13+, Expo SDK 57, React Native und TypeScript.

```bash
cd apps/mobile
npm ci
npm run typecheck
npm run start
```

Google Cast benötigt einen nativen Build; Expo Go genügt dafür nicht.

## Cast Phase 4

Der gemeinsame Header enthält den nativen Cast-Button; beim Medienstart wird eine bestehende Cast-Sitzung übernommen. In `app.json` ist der eigene, registrierte Test-Receiver `8D3B0BB9` konfiguriert; die Cast-Verfügbarkeit hängt von Empfängerfreigabe und nativer Integration ab. Eine Änderung der Receiver-ID in app.json erfordert einen neuen nativen Build. Laufzeit- und Gerätetests stehen aus.

## Geräte-Builds

Aus `apps/mobile` mit Zugriff auf das bestehende Expo-Projekt:

```bash
npx eas-cli build --platform android --profile preview
npx eas-cli build --platform ios --profile ios-device
```

Android liefert eine APK. Der iOS-Gerätebuild benötigt registrierte Geräte und passende Apple-Signierung. TestFlight nutzt das Profil `production` und erfordert einen Apple-Developer-Account. EAS verwaltet die effektiven Buildnummern remote.

## Verbindung

Jellyfin muss vom Smartphone und beim Casting auch vom Empfänger erreichbar sein. HTTPS wird empfohlen. Fortschritt und Favoriten gehören zum aktiven Jellyfin-Konto; lokale Downloads und Geräteeinstellungen bleiben lokal.

App-ID: `at.velaris.app`. [Unified Validation](https://github.com/Homiiboy/Velaris/actions/runs/52327321446) und [Android Build Validation](https://github.com/Homiiboy/Velaris/actions/runs/52327321276) für Cinema 5.0 waren erfolgreich. Signierte Geräte-Builds und die Abnahme von Playback/Casting bleiben separate Schritte.

[Zur Projektübersicht](../../README.md)
