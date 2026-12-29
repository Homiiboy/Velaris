# Velaris TV

<p align="center">
  <img src="../../assets/logos/VelarisWordmark.svg" alt="Velaris – Cinema" width="480" />
</p>

Native Android-TV-/Google-TV-App für Jellyfin. **Version 5.0.1**, versionCode 21.

## Cinema 5.0

- Bunte Velaris-Wortmarke und gemeinsame Cinema-Farbwerte.
- Einstellungen → Darstellung: fünf Farbpaletten, Akzente und OLED-Modus mit Fernbedienungsfokus.
- [Designsystem](../../packages/velaris-design/README.md) und bestehende native Wiedergabe-/D-Pad-Logik.

## Unified Profiles

Die Profilauswahl lädt Jellyfin-Profilbilder; integrierte Avatare können über den Editor zentral gespeichert werden. Lokale Avatare bleiben als Fallback. Geräteabnahme steht aus.

## Funktionen

- Profilwahl, Jellyfin-Anmeldung, Favoriten und synchronisierter Wiedergabefortschritt.
- Startseite mit Hero, Weiterschauen, Empfehlungen und Top 10.
- Vollständige Medienbibliotheken mit alphabetischer Sortierung und Seitennavigation.
- Kategorienabhängige Live-Suchvorschläge ab drei Zeichen.
- Detailseiten, Sammlungen, Staffeln und Episoden.
- Media3/ExoPlayer mit Clean-Minimal-Steuerung, Audio, Untertiteln, Qualität, 10-Sekunden-Sprüngen und Media-Segment-Skips.
- Automatische nächste Folge. Beim Schließen des Players bleibt die Detailseite geöffnet; von dort führt Zurück zum vorherigen Poster mit erhaltener Scrollposition.
- D-Pad-Navigation mit vollständig sichtbaren Kategorien und eigenständigen Seitenpfeilen.
- Glass-Genre-Auswahl für Filme, Serien, Anime und Anime Filme.
- Einzelne Skip-Buttons für Rückblick und Intro; Vorschau und Abspann können ebenfalls übersprungen werden, wenn keine nächste Folgenkarte angezeigt wird.
- Dynamische Folgenkarte unten rechts mit Vorschaubild, Titel, „Nächste Folge“ und Schließen. Erkannte Schlusssegmente lösen die Karte früher aus; der Countdown erscheint ausschließlich in den letzten zehn Sekunden bei aktivierter Automatik.
- Fokusanimation und lokal gespeicherte Einstellungen.

## Build und Installation

JDK 17, Android SDK 36 und Gradle 9.6+ bzw. Android Studio. Aus dem Repository:

```bash
cd apps/tv
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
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

Beim ersten Start ist `http://192.168.254.74:8097` als Jellyfin-Adresse vorausgefüllt. Bei Bedarf kann sie geändert werden. Nach dem Verbinden speichert die App die Adresse lokal. Ein Velaris-Web-Server ist nicht erforderlich.

Intro Skipper/TheIntroDB werden über Jellyfin Media Segments genutzt, sofern die Segmente bereitstehen.

## Intros, Rückblicke und nächste Folge (5.0.1)

- Jellyfin-Segmente `Recap` und `Intro` lösen eigene D-Pad-fähige Aktionen aus; beim Drücken springt der Player an das Ende des jeweiligen Segments.
- `Preview`, `Outro` bzw. `Credits` in der zweiten Folgenhälfte zeigen die nächste Folge bereits beim Segmentbeginn. Frühe Teaser werden nicht als Folgenende gewertet.
- Ohne aktives Schlusssegment kommt die Folgenkarte spätestens in der letzten Minute (maximal 10 % der Gesamtlaufzeit). Zwischen getrennten Schlusssegmenten kann die Karte wieder ausgeblendet werden, damit die eigentliche Handlung sichtbar bleibt.
- Die nächste Folge startet bei manuellem Drücken sofort. Die bestehende Autoplay-Option wartet weiterhin bis zum wirklichen Wiedergabeende; der Countdown beginnt zehn Sekunden vorher. „Schließen“ unterdrückt die Karte und den automatischen Wechsel für die aktuelle Folge.
- Die Optionen für automatisches Intro-/Rückblick-/Abspann-Skip bleiben erhalten. Ohne vom Server erkannte Segmente kann der Client keine Rückblicke oder Intros zuverlässig selbst erkennen.

Die neue Segment- und Timing-Logik wird durch `PlaybackSegmentPolicyTest` geprüft. Die Abnahme mit Jellyfin und einer echten TV-Fernbedienung steht aus.

Metadatenanbieter und Trakt arbeiten serverseitig. Wiedergabe-Diagnose über die INFO-Taste, soweit auf der Fernbedienung verfügbar.

## Technik

| Eigenschaft | Wert |
| --- | --- |
| Application ID | `com.novarion.velaristv` |
| Version / Code | 5.0.1 / 21 |
| Android API | min. 26, target 34, compile 36 |
| Player | AndroidX Media3 1.8.0 |

Die [Android TV CI für 5.0.0](https://github.com/Homiiboy/Velaris/actions/runs/52327321334) war am 28. Dezember 2026 erfolgreich. Die Abnahme auf einem echten Fernseher steht aus.

[Zur Projektübersicht](../../README.md)

## Serien und Anime

Die Serienansicht und die zugehörige Suche grenzen Anime anhand der erkannten Anime-Bibliotheken und expliziter Anime-Genres aus. Die Bibliothek „Serien“ wird bevorzugt als Quelle verwendet. Für nicht gekennzeichnete Titel außerhalb der Anime-Bibliotheken ist keine automatische Einordnung möglich.

## Kategorien und Zurück-Taste

Serien und Filme blenden Titel aus den erkannten Anime-, Cartoon- und Animationsbibliotheken aus. Cartoons schließen Anime aus. Animation schließt Anime und Cartoons aus. Explizite Genre-Tags werden ebenfalls berücksichtigt. Ohne passende Bibliotheksnamen oder Genre-Tags kann Velaris Titel nicht sicher zuordnen.

Auf der Startseite beendet die Zurück-Taste die App unmittelbar und entfernt den Android-Task. Auf Unterseiten bleibt die bisherige Zurück-Navigation erhalten.

## Standardserver

Die TV-App verwendet bei einer Neuinstallation `http://192.168.254.74:8097` aus dem gemeinsamen Design und als lokalen Fallback. Bereits gespeicherte Serveradressen bleiben erhalten.

## Rücknavigation

Der Player kehrt zur geöffneten Detailseite zurück. Beim Zurückgehen von dort bleiben Kategorie, Fokus und Scrollposition erhalten. Direkt aus einem Poster gestartete Wiedergabe öffnet beim Zurückgehen die zugehörige Detailseite.
