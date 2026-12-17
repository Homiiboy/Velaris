# Velaris TV

<p align="center">
  <img src="branding/NewAppIcon.png" alt="Velaris TV Logo" width="160" />
  <img src="branding/VelarisBannerTV.png" alt="Velaris TV Banner" width="320" />
</p>

Native Android-TV-/Google-TV-App für Jellyfin. **Version 4.5.0**, versionCode 14.

## Unified Profiles

Die Profilauswahl lädt Jellyfin-Profilbilder; integrierte Avatare können über den Editor zentral gespeichert werden. Lokale Avatare bleiben als Fallback. Geräteabnahme steht aus.

## Funktionen

- Profilwahl, Jellyfin-Anmeldung, Favoriten und synchronisierter Wiedergabefortschritt.
- Startseite mit Hero, Weiterschauen, Empfehlungen und Top 10.
- Vollständige Medienbibliotheken mit alphabetischer Sortierung und Seitennavigation.
- Kategorienabhängige Live-Suchvorschläge ab drei Zeichen.
- Detailseiten, Sammlungen, Staffeln und Episoden.
- Media3/ExoPlayer mit Clean-Minimal-Steuerung, Audio, Untertiteln, Qualität, 10-Sekunden-Sprüngen und Media-Segment-Skips.
- Automatische nächste Folge und Rückkehr zur vorherigen Kategorie beim Schließen des Players.
- D-Pad-Navigation, Fokusanimation und lokal gespeicherte Einstellungen.

## Build und Installation

JDK 17, Android SDK 36 und Gradle 9.6+ bzw. Android Studio. Aus dem Repository:

```bash
cd apps/tv
gradle :app:lintDebug :app:assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`. Alternativ die Debug-APK aus [GitHub Actions](https://github.com/Homiiboy/Velaris/actions) beziehen.

Mit installiertem ADB, aktiviertem Netzwerk-Debugging und der tatsächlichen TV-Adresse:

```bash
adb connect TV_IP:5555
adb devices -l
adb -s TV_IP:5555 install -r app/build/outputs/apk/debug/app-debug.apk
```

Bei abweichender Signatur ist ein direktes Update nicht möglich. Eine Deinstallation löscht lokale Anmeldung und Einstellungen.

## Jellyfin

Beim ersten Start die erreichbare Jellyfin-Adresse eingeben, z. B. `http://192.168.1.50:8096`. Ein Velaris-Web-Server ist nicht erforderlich.

Intro Skipper/TheIntroDB werden über Jellyfin Media Segments genutzt, sofern die Segmente bereitstehen. Metadatenanbieter und Trakt arbeiten serverseitig. Wiedergabe-Diagnose über die INFO-Taste, soweit auf der Fernbedienung verfügbar.

## Technik

| Eigenschaft | Wert |
| --- | --- |
| Application ID | `com.novarion.velaristv` |
| Version / Code | 4.5.0 / 14 |
| Android API | min. 26, target 34, compile 36 |
| Player | AndroidX Media3 1.8.0 |

Der Quellcode ist aktualisiert; APK-Build und Abnahme der neuen Funktionen auf echten Geräten sind separat zu prüfen.

[Zur Projektübersicht](../../README.md)
