# Velaris TV

<p align="center">
  <img src="../../assets/logos/VelarisWordmark.svg" alt="Velaris – Cinema" width="480" />
</p>

Native Android-TV-/Google-TV-App für Jellyfin. **Version 6.2.7**, versionCode 36.

## 6.2.7 – Deutsche Forced-Untertitel

- Im Automatikmodus wird eine unterstützte deutsche Forced-Spur bevorzugt (Media3-Forced-Flag oder eindeutige Titelkennzeichnung). Ohne passende Spur bleibt die native Media3-Standardauswahl bestehen. Vollständige deutsche Spuren werden nicht als Forced behandelt.
- Das Menü unterscheidet Automatik, Untertitel aus und manuell gewählte Audio-/Textspuren. Eine manuelle Textwahl bzw. Aus bleibt innerhalb des Titels erhalten; beim Titelwechsel gilt wieder Automatik.
- Externe SRT/SubRip-Dateien werden aus den PlaybackInfo-Medienstreams der ausgewählten Jellyfin-Quelle mit korrektem Index als native Media3-Textspuren eingebunden. Andere externe Formate werden nicht zusätzlich geladen. Fehlende/unerreichbare SRT-Dateien liefern keine Cues, statt einen Streamwechsel auszulösen.
- Keine Änderung an Seek, Resume, PlaybackInfo-Fallback oder der permanenten APK-Signatur. Für Titel mit externen SRT-Spuren wird der spekulative Progressive-Preload nicht konsumiert, damit Media3 die Textspuren zusammen mit dem Video laden kann.
- Voraussetzung: Jellyfin muss eine passende Forced-Spur bereitstellen; die App übersetzt keine Dialoge automatisch. Reale Geräteabnahme mit Direct Play und Transcoding steht aus.

## 6.2.6 – Widersprüche nach dem PositionGuard bereinigt

- Der Fortschrittsschutz ist zeitlich begrenzt: Nach 30 Sekunden tatsächlicher Wiedergabe gilt die reale Position. Zuvor konnte ein unerreichbares Ziel oder die native Neustart-Taste alle weiteren Fortschrittsmeldungen des Titels blockieren.
- Bei nicht spulbaren Quellen läuft Direct Play weiter, bis der Server den spulbaren Stream angeboten hat. Lehnt er ab oder startet der Stream nicht, bleibt es bei Direct Play; kein Fehlerdialog und kein Wechsel im Kreis.
- Automatisches Überspringen hebt bewusstes Zurückspulen in ein Intro nicht mehr auf. Der Button bleibt verfügbar.
- Pause wirkt auch während des Ladens. Der Bildschirm bleibt während der Wiedergabe an. Verbinden einer Fernbedienung oder Tastatur startet den Player nicht mehr neu.
- Ist die Videospur auf dem Gerät nicht decodierbar, wird einmal der kompatible Stream angefordert statt nur Ton abzuspielen.
- Menüs: Aktionen beim langen Drücken auf ein Poster sind sichtbar; Zurück führt aus Unterseiten direkt in die Einstellungen.

## 6.2.5 – Native Wiedergabe ohne aktiven PositionGuard

- Media3 steuert Resume, Laufleiste, ±15 Sekunden und Wiedergabeende nativ. Zeitangabe, Kapitelaktionen und nächste Folge folgen der tatsächlichen Player-Position, auch bei einer noch nicht bestätigten Fortschrittsmeldung.
- Der PositionGuard mit erzwungener Seek-Korrektur, Fehlerdialog und Pause bei Positionsabweichung wurde entfernt. Der passive Checkpoint-Filter verwirft lediglich unsichere Fortschrittsmeldungen an Jellyfin; ein ausdrückliches erneutes Spulen kann einen neuen Checkpoint bestätigen.
- Die einmalige Ausweichquelle aus 6.2.4 bleibt ausschließlich bei nachweislich nicht spulbaren endlichen Direct-Play-Quellen aktiv; Positionsabweichungen allein lösen keinen Streamwechsel mehr aus. Echte Player-/Serverfehler werden weiterhin behandelt.
- Regression: echte native MP4-Wiedergabe mit testweise unbestätigtem Fortschritt, länger als der alte Korrektur-Timeout; keine Unterbrechung, Live-Zeitangabe, danach regulärer ±15s-Sprung in derselben Sitzung.

## 6.2.4 – Spulbare Quelle bei fehlgeschlagenem Direct Play (historisch)

- Normale, spulbare MP4-/MKV-Quellen bleiben Direct Play. Bei einer tatsächlich nicht spulbaren, endlichen Quelle oder nachhaltig falscher Position nach nativer Korrektur fordert der Player einmal einen Server-Stream für dieselbe Medienquelle an. Audio-/Video-Stream-Copy ist erlaubt; Jellyfin entscheidet, ob Transcoding nötig ist.
- Die Zielposition und der zuletzt bestätigte Fortschritt bleiben erhalten. Normale Pufferung und native Seeks lösen keinen Streamwechsel aus. Diagnose-Logs enthalten Positionswerte, Wiedergabestatus und Seek-Fähigkeit, aber keine URLs oder Tokens.
- Neue synthetische Regression: fragmentierte MP4-Datei ohne Seek-Index, einmaliger HLS-Wechsel an gespeicherter Position sowie anschließende native Vor-/Rücksprünge.

## 6.2.3 – Wiedergabe-Engine aus 5.0.0

- Wieder die Media3-Standardpufferung und die Ladefolge aus Git-Stand `8abc5e1` (5.0.0): Quelle setzen, Resume-Position setzen, vorbereiten, wiedergeben. Weiterhin ein einziger ExoPlayer.
- Native absolute Seeks und 15s-Sprünge auf dem vorhandenen Stream; keine erneute PlaybackInfo-Aushandlung bei normaler Pufferung oder Positionsabweichung. Kompatibler Ersatzstream nur bei einem tatsächlichen, passenden Media3-Playerfehler (höchstens einmal pro Titel/Versuch).
- Positionsschutz bleibt für Meldungen an Jellyfin aktiv: Keyframe- und Zeitabweichungen werden toleriert; bei einem bestätigten Reset maximal eine native Korrektur im selben Stream, bei anhaltender Abweichung keine falsche Fortschrittsmeldung.
- Die modernen Funktionen bleiben: Direct-Play-Profile für kompatible MP4/MKV, sekundengenaue Laufleistenbedienung, Intro/Rückblick/Vorschau, Credit-Szenen, nächste Folge, Bibliothek, UI und Staffelwahl.
- Neue echte MP4-Episodenregression mit langem GOP, HTTP-Ranges, gespeicherter Nicht-Keyframe-Position beim Resume, mehreren Sprüngen während der Wiedergabe und erneutem Resume nach Verlassen.

## 6.2.2 – Player-Fokus und Seek-Hotfix (historisch)

- Pfeil nach unten fokussiert die native Laufleiste direkt aus der Wiedergabe oder dem mittleren Transportbereich, auch wenn die Steuerung zuvor verborgen war. Pfeil nach oben führt zum Play/Pause-Button. Das Anwählen benötigt keinen ausgelösten 15-Sekunden-Sprung.
- Media3 hält Vor-/Rücklaufpuffer für kurze Sprünge, mit kleinerem Profil auf Geräten mit wenig RAM; verkürzte Rebuffer-Schwelle. Exakte 1-Sekunden-Schritte und der geschützte Wiedergabefortschritt bleiben erhalten.
- Für von Jellyfin bestätigte H.264/AAC-/MP3-Matroska-Dateien ist Direct Play möglich. Inkompatible Quellen behalten den Transcoding-Fallback. Der spekulative Start-Cache bleibt auf MP4/MOV begrenzt.
- Native D-Pad-Regressionen mit MP4, Matroska und HLS-VOD: Fokus vor dem ersten Sprung, 1s-Schritte, ±15s ohne erneute PlaybackInfo-Aushandlung, lokale Seek-Zeit. Die tatsächliche Ladezeit auf dem Fernseher hängt weiterhin von Server, Netzwerk, Codec und Puffer ab.

## 6.2.1 – Header-Hotfix

- Die Breite der Profil-Schaltfläche und Kategorien wird anhand der tatsächlich skalierten Schrift (inklusive Fettschrift und Innenabstand) berechnet. Text bleibt auf eine sichtbare Zeile begrenzt; die Kategorie-Paginierung nutzt identische Breiten.
- Neuer nativer Regressionstest prüft vollständige Beschriftungen im Header, Überlappungen und den fokussierten Profil-Button bei beiden QA-Schriftgrößen.
- Die APK wird erst nach der vollständigen unveränderten QA-Freigabe veröffentlicht.

## 6.2.0 – Staffelwahl

- Beim Öffnen der Serie wird die Staffel der zuletzt gesehenen Episode gemäß Jellyfin-Verlauf des aktiven Profils ausgewählt. Ohne Verlauf gilt Staffel 1 bzw. die erste reguläre Staffel. Wenn kein Zeitstempel existiert, dient die bekannte Abspiel-/Gesehen-Information in Episodenreihenfolge als Fallback.
- Die aktuell ausgewählte Staffel bleibt in der geschlossenen Auswahl und in der Liste mit der gewählten Velaris-Akzentfarbe hervorgehoben, unabhängig vom Fernbedienungsfokus. Beim Öffnen des Menüs liegt der Fokus auf der gewählten Staffel.
- Rückkehr aus dem Player folgt der tatsächlich bestätigten Episode, auch nach einem automatischen Staffelwechsel; manuelle Staffelwahl bleibt bei normalen Detail-Aktualisierungen erhalten.

## Release-Qualität – in 6.2.0 enthalten

- Vollständige Katalog- und Episodenpaginierung, auch bei mehr als 1000 Folgen; keine verschachtelten, auf denselben Threadpool wartenden Serienabfragen.
- Sitzungs- und bildschirmgebundene asynchrone Ergebnisse, Fehlerzustände mit Wiederholen und aktualisierte Detailansicht nach der Wiedergabe.
- Responsive Header-/Poster-/Such-/Detail- und Player-Geometrie, scrollbare Anmeldeformulare, getrennte Player-Titel-/Zeitzeile und begrenzte Kapitelaktionsfläche.
- Player-Resume bei Activity-Neuerstellung, passiver Fortschrittsschutz (seit 6.2.5), vollständige Episodenauswahl; vorhandene Kapitel-/Credit-Schutzregeln bleiben aktiv.
- Neuer [Release-QA-Plan](RELEASE_QA.md), JVM-Regressionstests und Android-Emulator-Smoke-Tests mit eigenem Testserver und synthetischem, stummem Video. Die Debug-APK wird erst nach grünen Emulator-, Design-, Unit- und Lint-Prüfungen bereitgestellt; die stabile Freigabe setzt zusätzlich die Geräteabnahme voraus.

## Player – 5.1 Alpha 4 (Hotfix)

- „Weiterschauen“ prüft den Fortschritt der ausgewählten Folge erneut bei Jellyfin. Ein jüngerer, noch ausstehender Fortschritt desselben Profils kann bei fehlgeschlagener Synchronisation lokal übernommen werden.
- Wiedergabefortschritt wird nach bestätigter Wiedergabe, bei Pause, nach bestätigtem Spulen, alle zehn Sekunden und beim Verlassen gemeldet. Meldungen bleiben über das Schließen des Players hinaus geordnet und enthalten Medienquellen-/Wiedergabesitzungsdaten.
- Resume, ±15 Sekunden, sekundengenaue Laufleiste, Kapitel-Sprünge und Streamwechsel schützen das gewünschte Ziel separat vor einem unbeabsichtigten Reset auf null. Seit 6.2.5: Nur bei einer nicht spulbaren endlichen Direct-Play-Quelle kann einmal ein spulbarer Server-Stream angefordert werden; bei echten Decoder-/HTTP-Fehlern bleibt der kompatible Stream als separate Ausweichlösung verfügbar. Eine unbestätigte Position führt ausschließlich zum Zurückhalten der Fortschrittsmeldung, nie zu einer erzwungenen Korrektur oder einem Streamwechsel.
- Regressionstests in `TvPlaybackRecoveryPolicyTest`; Geräteabnahme mit Jellyfin Direct Play und Transcoding steht aus.

## Player – Alpha 3

- Pfeil nach unten öffnet die native, fokussierbare Laufleiste, Pfeil nach oben führt zum Play/Pause-Button. Auf der Laufleiste: Pfeil links/rechts um jeweils exakt 1 Sekunde; gedrückt halten für wiederholte Schritte. Media3 übernimmt den tatsächlichen Seek.
- Vor-/Zurück-Tasten und Media-Tasten der Fernbedienung verwenden einheitlich 15 Sekunden. Alle Funktionen gelten für seekbare Filme, Folgen und Animes; nicht seekbare Streams bleiben deaktiviert.
- Manuelle Zeitwahl hat Vorrang vor automatischen Kapitelaktionen während des Scrubbings; die bestehende Mid-/Post-Credit-Logik bleibt erhalten.

## Performance Engine – Alpha 2

- Startseitenreihen laden unabhängig und werden einzeln ergänzt, ohne bereits eingeblendete Reihen erneut zu erzeugen.
- Eigene priorisierte Katalog- und Bildworker, sitzungsisolierter Menücache und bedarfsgerechte Poster-Auflösung.
- Sichtbare beziehungsweise nahe Poster werden zuerst geladen; Artwork-Cache im RAM und begrenzter, altersbasierter Plattencache.
- Horizontaler RecyclerView für Medien- und Top-10-Reihen; vertikale Viewport-Slots für Startseite, paginierte Bibliotheksraster und lange Episodenlisten. Ferne Slots geben Karten frei, ausgewählte Karten und horizontale Positionen werden logisch wiederhergestellt.
- Player-Preloading bei längerem Fokus auf einer startbaren Film-/Folgenaktion und bei nahender nächster Folge: höchstens 2 MiB eines sicher erkannten Direct-Play-Streams. Keine spekulativen Transcodes, keine zusätzlichen Player-Instanzen oder Wiedergabemeldungen. Einstellungen → Wiedergabe → Player-Preloading.
- Profilwechsel, Navigation und Wiedergabefortschritt bleiben berücksichtigt. Die endgültige TV-Geräteabnahme steht aus.
- [Benchmark-Verfahren, technische Entscheidungen und nächste Phasen](PERFORMANCE.md).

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
- Media3/ExoPlayer mit Clean-Minimal-Steuerung, Audio, Untertiteln, Qualität, 15-Sekunden-Sprüngen, sekundengenauer Laufleiste und Media-Segment-Skips.
- Automatische nächste Folge. Beim Schließen des Players bleibt die Detailseite geöffnet; von dort führt Zurück zum vorherigen Poster mit erhaltener Scrollposition.
- D-Pad-Navigation mit vollständig sichtbaren Kategorien und eigenständigen Seitenpfeilen.
- Glass-Genre-Auswahl für Filme, Serien, Anime und Anime Filme.
- Einzelne Skip-Buttons für Rückblick und Intro; Vorschau und Abspann können ebenfalls übersprungen werden, wenn dies keine bekannte Bonus-Szene überspringt; Filmabspänne werden nicht pauschal übersprungen.
- Kompakte transparente Aktion unten rechts mit Folgentitel, „Nächste Folge“ und Schließen, ohne Vorschaubild und mit TV-Sicherheitsabständen. Erkannte Schlusssegmente lösen die Aktion früher aus; der Countdown erscheint ausschließlich in den letzten zehn Sekunden bei aktivierter Automatik.
- Fokusanimation und lokal gespeicherte Einstellungen.

## Build und Installation

JDK 17, Android SDK 36 und Gradle 9.6+ bzw. Android Studio. Aus dem Repository:

```bash
cd apps/tv
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`. Alternativ die versionierte Debug-APK `velaris-tv-6.2.7-debug.apk` aus [GitHub Actions](https://github.com/Homiiboy/Velaris/actions) beziehen.

Mit installiertem ADB, aktiviertem Netzwerk-Debugging und der tatsächlichen TV-Adresse:

```bash
adb connect TV_IP:5555
adb devices -l
adb -s TV_IP:5555 install -r app/build/outputs/apk/debug/app-debug.apk
```

Bei abweichender Signatur ist ein direktes Update nicht möglich. Eine Deinstallation löscht lokale Anmeldung und Einstellungen.

### Fester Signaturschlüssel

Die Android TV CI signiert jede APK mit demselben Schlüssel, damit Updates die Anmeldung behalten. Der Schlüssel liegt nicht im Repository, sondern in zwei Repository-Secrets:

- `VELARIS_TV_KEYSTORE_BASE64`: PKCS12-Keystore (Alias `velaris-tv`), Base64-kodiert
- `VELARIS_TV_KEYSTORE_PASSWORD`: Passwort für Keystore und Schlüssel

Die CI vergleicht den Zertifikat-Fingerabdruck jeder APK mit dem erwarteten Wert. Fehlen beide Secrets, etwa bei Pull Requests aus Forks, endet der Dateiname auf `-throwaway-key.apk`; eine solche APK kann eine installierte App nicht aktualisieren. Geht der Schlüssel verloren, ist eine Neuinstallation auf allen Geräten nötig.

Für lokale Builds mit demselben Schlüssel `VELARIS_TV_KEYSTORE_FILE` (absoluter Pfad) und `VELARIS_TV_KEYSTORE_PASSWORD` als Umgebungsvariablen setzen. Ohne sie gilt der lokale Debug-Schlüssel.

## Jellyfin

Beim ersten Start ist `http://192.168.254.74:8097` als Jellyfin-Adresse vorausgefüllt. Bei Bedarf kann sie geändert werden. Nach dem Verbinden speichert die App die Adresse lokal. Ein Velaris-Web-Server ist nicht erforderlich.

Intro Skipper/TheIntroDB werden über Jellyfin Media Segments genutzt, sofern die Segmente bereitstehen.

## Intros, Rückblicke und nächste Folge (5.0.2)

- Jellyfin-Segmente `Recap` und `Intro` lösen eigene D-Pad-fähige Aktionen aus; beim Drücken springt der Player an das Ende des jeweiligen Segments.
- `Preview`, `Outro` bzw. `Credits` in der zweiten Folgenhälfte zeigen die nächste Folge bereits beim Segmentbeginn. Frühe Teaser werden nicht als Folgenende gewertet.
- Ohne aktives Schlusssegment kommt die Folgenaktion spätestens in der letzten Minute (maximal 10 % der Gesamtlaufzeit). Zwischen getrennten Schlusssegmenten kann die Aktion wieder ausgeblendet werden, damit die eigentliche Handlung sichtbar bleibt.
- Die nächste Folge startet bei manuellem Drücken sofort. Die bestehende Autoplay-Option wartet weiterhin bis zum wirklichen Wiedergabeende; der Countdown beginnt zehn Sekunden vorher. „Schließen“ unterdrückt die Aktion und den automatischen Wechsel für die aktuelle Folge.
- Die Optionen für automatisches Intro-/Rückblick-/Abspann-Skip bleiben erhalten; beim Abspann greifen die Schutzregeln für Bonus-Szenen und Filme. Ohne vom Server erkannte Segmente kann der Client keine Rückblicke oder Intros zuverlässig selbst erkennen.

Eindeutig benannte Kapitel (`Rückblick`, `Intro`, `Vorschau`, `Abspann`) ergänzen fehlende Segmente, wenn eine belastbare Kapitelgrenze vorhanden ist. Bei überlappenden gleichartigen Angaben haben Jellyfin Media Segments Vorrang.

## Mid-/Post-Credit-Szenen (5.0.2)

- Velaris lädt Jellyfin-Kapitel mit `StartPositionTicks` für die tatsächlich ausgewählte Medienquelle. Die Zeitwerte werden in Millisekunden umgerechnet und gegen die reale Laufzeit geprüft; Kapitel anderer Fassungen werden nicht übernommen.
- Beispiel: `End Credits` → `Mid-Credit Scene` → `End Credits` → `Post-Credit Scene`. Auch eindeutige deutsche Bezeichnungen wie „Szene während des Abspanns“ und „Szene nach dem Abspann“ werden unterstützt.
- In gekennzeichneten Abspannabschnitten erscheint die Aktion für die nächste ausdrücklich benannte Szene. Sie springt genau an deren Kapitelstart. Während einer bekannten Bonus-Szene und vor einer noch ausstehenden Szene werden übergreifende Skip- und Next-Aktionen gesperrt.
- Generische Kapitelnummern reichen zur Erkennung nicht aus. Die App errät keine Szenenzeiten. Ohne verlässliche Kapitel wird kein Bonus-Szenen-Sprung angeboten; Filmabspänne werden nicht automatisch übersprungen.

Die Segment-, Kapitel-, Timing- und Sicherheitsabstandslogik wird durch `PlaybackSegmentPolicyTest` und `CreditChapterPolicyTest` geprüft. Die Abnahme mit einem realen Jellyfin-Server und einer echten TV-Fernbedienung steht aus.

Metadatenanbieter und Trakt arbeiten serverseitig. Wiedergabe-Diagnose über die INFO-Taste, soweit auf der Fernbedienung verfügbar.

## Technik

| Eigenschaft | Wert |
| --- | --- |
| Application ID | `com.novarion.velaristv` |
| Version / Code | 6.2.7 / 36 |
| Android API | min. 26, target 34, compile 36 |
| Player | AndroidX Media3 1.8.0 |

Die [Android TV CI für 5.0.2](https://github.com/Homiiboy/Velaris/actions/runs/52722155570) war am 30. Dezember 2026 erfolgreich. Die Abnahme auf einem echten Fernseher steht aus.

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
