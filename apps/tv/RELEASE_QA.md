# Velaris TV – Release-Gate 6.2.7

**Prüfstand: 6.2.7 (versionCode 36).** Kein Stable-Tag. Die Liste beschreibt den Code-Audit, die eingerichteten Prüfungen und die noch erforderliche Abnahme – nicht einen garantierten fehlerfreien Release.

## Behobene Code-Risiken

| Bereich | Befund | Korrektur / Regression |
|---|---|---|
| Player | Neustart oder Verlust des Fortschritts bei Seek/Resume, App-Unterbrechung | Bestätigte Position separat vom Seek-Ziel, periodische Meldungen, native Korrektur ohne neue Stream-Aushandlung, oberes Laufzeitlimit und kein erzwungener Streamwechsel bei Pufferung. Positions- und Geräte-Smoke-Tests. |
| Player | Mehrere Streamfehler, alte Audio-/Episoden-Dialoge | Ein kompatibler Fallback nur bei tatsächlichem Media3-Fehler, eine native Positionskorrektur je unbestätigter Anforderung, UI-/Player-Identität prüfen, Dialoge beim Stop schließen. |
| Player / Serien | Auf 1000 Folgen begrenzte Episodenlisten | Vollständige paginierte Liste; Cache pro Serie, richtige Nachfolge auch über Staffelgrenzen. |
| Kapitel | Automatischer Abspann-Skip ohne verifizierte Kapitel | Kein Schluss-Skip bei ausgefallener Kapitelabfrage; bekannte Mid-/Post-Credit-Szenen schützen. |
| Bibliothek | Verschachtelte Futures im selben Threadpool | Eine paginierte Serienabfrage, Staffelzuordnung über SeasonId/Index; kein Warten auf denselben Pool. |
| Bibliothek | Mehrere passende Bibliotheken nur teilweise erfasst | Alle exakt zugeordneten Bibliotheks-IDs berücksichtigen, eindeutige Titel, vollständige Seiten. |
| Navigation | Späte Abfragen ersetzen inzwischen geöffnete Seiten | Route + Account-Snapshot, veraltete GETs abbrechen, Ergebnisse verwerfen. |
| Player / Startseite | Hero sendet Series-ID an Player | Play ausschließlich bei abspielbaren Typen; Serie führt zur Serienansicht. |
| Synchronisation | Alte Detailseite nach Verlassen des Players | Neu abfragen, Staffel/Scroll/Fokus soweit möglich wiederherstellen, Weiterschauen aktualisieren. |
| UI | Feste Maße, abgeschnittene Buttons und Poster | Responsive Karten-/Suchbreiten, Zeilenlimits, scrollbare Formulare, skalierbare Texte, gesonderte Player-Zonen, begrenzte Aktionen. |
| Performance | Temporäre Bildfehler bleiben leer | Ein begrenzter Wiederholversuch, weiterhin größenbegrenzter Bildercache. |
| Sitzung | Token und lokales Profil in Android-Backup | Systembackup deaktiviert; kein Export der Zugangsdaten über den regulären Backup-Pfad. |

## Deutsche Forced-Untertitel (6.2.7)

- Unit-Tests: deutsche Sprachcodes und Labels, Forced-Flag, Ausschluss von Volluntertiteln und anderen Sprachen, Filter und URL der SRT-Spuren.
- Instrumentation: native MP4-Wiedergabe mit drei SRT-Spuren (Deutsch komplett, Englisch Forced, Deutsch Forced), automatische Auswahl, manuelles Aus und erneute Automatik ohne neues PlaybackInfo. 404 auf dem Untertitel-Endpunkt darf den Film nicht unterbrechen.
- Geräteabnahme: Film mit deutschem Forced-Track (z. B. District 9), interner MKV-Track und externe SRT, Untertitel aus/ein, ±15 Sekunden, Weiterschauen, HLS-Fallback. Prüfen, dass weder vollständige Untertitel fälschlich als erzwungen ausgewählt noch Dialoge doppelt angezeigt werden.

## Begrenzter Fortschrittsschutz (6.2.6, historisch)

- Unit-Tests: Freigabe nach 30 Sekunden echter Wiedergabe (Pausen zählen nicht), neues Schutzfenster nach einem Seek, Zurückspulen in ein Intro.
- Instrumentation: abgelehnter Server-Stream lässt Direct Play weiterlaufen; nativer Neustart wird als neuer Fortschritt gemeldet; Bildschirm bleibt an.
- Am TV prüfen: nicht spulbare Datei mit und ohne Transcoding-Berechtigung, Intro mit aktivem Auto-Skip zurückspulen, 20 Minuten ohne Eingabe abspielen, Bluetooth-Fernbedienung während der Wiedergabe verbinden, Poster lange drücken.

## Passive Fortschrittsmeldung (6.2.5, historisch)

- Die Wiedergabe und die sichtbare Zeit folgen ausschließlich Media3. Bei unbestätigter Position werden nur Fortschrittsmeldungen zurückgehalten; keine Korrektur-Seeks, Fehlerdialoge, Pausen oder erzwungenen Streamwechsel wegen einer Positionsabweichung.
- Zusätzliche Instrumentation: echte native MP4-Wiedergabe, testweise unbestätigter Checkpoint für mindestens zehn Sekunden realer Wiedergabe, danach Live-Zeitangabe und normaler Fernbedienungssprung. Der Test injiziert ausschließlich den Checkpoint, nicht den Playerzustand. Ein PlaybackInfo-Aufruf, keine falsche Fortschrittsmeldung.
- Fallback mit erlaubtem Stream-Copy bleibt bei tatsächlicher fehlender Spulbarkeit aktiv. Die bisherigen Resume-/MP4-/MKV-/HLS-/Timeline- und UI-Regressionen bleiben erhalten. Reale Geräteabnahme bleibt erforderlich.

## Spulbarkeit und Quellenwechsel (6.2.4, historisch)

- Synthetische fragmentierte MP4 ohne Zeitindex (kein sidx/mfra): zunächst Direct Play, dann bei tatsächlich nicht spulbarer Timeline einmalig HLS an 18s. Anforderung auf dieselbe Medienquelle beschränkt; Stream-Copy erlaubt. Native ±15s ohne weitere Verhandlung und kein irrtümlicher Fortschritt bei null.
- Diagnostik protokolliert erste Videoframe-Position, Ziel, Dauer, Playerzustand, Timeline-/Seek-Command-Fähigkeit und Grund des begrenzten Fallbacks ohne URL/Token. Kein Rückgriff auf Transcoding bei normalem Puffern.
- Physische TV-Abnahme mit der konkret betroffenen MP4-Episode bleibt erforderlich.

## Automatische Prüfung aller Menüs

`TvUiAuditTest` öffnet im Emulator Profilauswahl, Startseite, Bibliotheken, Sammlungen, Detailseiten, Suche, alle Einstellungen und die Anmeldung mit langen Titeln, scrollt durch jede Seite und meldet abgeschnittene Texte, Elemente außerhalb des Bildschirms und Überlappungen. Die Funde stehen als Fehlermeldung direkt am Pull Request und in `build/release-ui/ui-audit.txt`.

## Player-Engine (6.2.3)

- Gegenstand der Rückkehr zur Wiedergabe-Engine aus 5.0.0: Standard-LoadControl, native Seek- und Resume-Reihenfolge; die UI aus 6.2.2 bleibt.
- Regression der Positionsbeobachtung: lange Pufferung, native Seek-Adjustments, nahe Zeitabweichungen, echter Reset, maximal eine Korrektur auf derselben Quelle, sichere Bestätigung, kein Fortschrittsverlust.
- Zusätzliche Instrumentation: 120s-MP4-Episode mit achtsekündigem GOP, Range-Requests und 150ms künstlicher Antwortverzögerung; Resume an 43,5s, wiederholte ±15s während der Wiedergabe, zweiter Resume nach Exit; ein PlaybackInfo-Aufruf je normaler Sitzung, kein HLS-Fallback, keine Nullposition. Die physische TV-Abnahme bleibt erforderlich.

## Player-Fokus und Seek (6.2.2, historisch)

- Tatsächliche D-Pad-Ereignisse fokussieren die Laufleiste aus versteckter Steuerung und aus Play/Pause vor jedem Seek. Auf/Ab-Rückweg, zwei 1-Sekunden-Schritte und ±15s bestätigen; kein zweiter PlaybackInfo-Aufruf und kein Reset auf null. Lokale synthetische MP4-, MKV- und HLS-VOD-Quellen; Seek-Grenze 10 Sekunden je Test im Emulator, keine Garantie für die echte Serverlatenz.
- Alte Native-Media3-Navigation beibehalten, Fokusweg explizit ergänzt. Bei bereits bestätigten seekbaren Quellen kein erzwungener Streamwechsel. Neue Media3-Pufferprofile und MKV-Direct-Play-Profile in Unit-Tests.
- QA-Screenshot `timeline.png` zeigt den per Fernbedienung fokussierten Scrubber. Auf dem physischen TV insbesondere MKV/HLS und Rückwärtsseek nach längerem Abspielen messen.

## Staffelwahl (6.2.0)

`TvSeasonSelectionPolicyTest` prüft Zeitstempel-Reihenfolge (auch Rewatch), teilgesehene Episoden, lokale ausstehende Fortschrittsmeldungen, fehlende Zeitstempel, Specials, bewusst gewählte Staffel bei Detail-Aktualisierung und den Wechsel über Staffelgrenzen. Auf dem TV prüfen: aktuell ausgewählte Staffel hat auch ohne Fokus einen Akzent; Öffnen der Staffelliste beginnt auf der ausgewählten Option; Rückkehr aus dem Player wählt die zuletzt abgespielte Staffel.

## Automatisierte Freigabekriterien

Die Android TV CI veröffentlicht die versionierte Debug-APK erst, nachdem beide nativen Emulator-Matrizen (kompakt und große Schrift), Projekt-/Designprüfungen, Unit-Tests, Lint und der Build erfolgreich waren. Der wiederverwendbare QA-Workflow kann zusätzlich manuell ausgeführt werden. Die UI-Evidenz muss echte PNG-Dateien enthalten; die Test-App kopiert sie vor dem Deinstallieren durch Gradle in einen temporären Emulatorpfad. Die physische Geräteabnahme bleibt ein eigener Freigabeschritt. Der einmalige Vollbild-Systemhinweis des frischen Telefon-Emulators wird vor der QA bestätigt, damit die Systemoberfläche weder Screenshots überlagert noch D-Pad-Ereignisse abfängt; die App selbst bleibt unverändert.

- `node scripts/check-unified.cjs` und `node scripts/check-palettes.cjs`: gemeinsamer Brand-/Designvertrag (keine Messung eines TV-Screenshots).
- `gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` (Android TV CI).
- `gradle :app:connectedDebugAndroidTest` auf dem Android-Emulator. Zwei Viewports und Schriftgrößen im Workflow **Android TV Release QA**. Testserver und Testvideo sind vollständig synthetisch; der Test verändert weder die echte Jellyfin-Bibliothek noch Benutzerprofile. Geprüft werden vollständige Header-Beschriftungen (auch bei Profil-Fokus), Login-Buttons, Home-Hero, Serienaktionen, Direct-Play-Resume, +15s-Sprung, sichtbare Grenzen und Überschneidungen der geprüften Buttonreihen. PNG-Screenshots und native Testberichte werden als CI-Artefakte bereitgestellt.
- `TvReleasePolicyTest`: 1300 Folgen, wiederholte Seiten, Staffelzuordnung, geschützte Session/Route, responsive Geometrie, Resume-Precedence.
- Weiterhin alle bisherigen Kapitel-, Transport-, Performance-, Bibliotheks- und Recovery-Tests.

## TV-Geräteabnahme vor Stable (Blocker)

| Bereich | Testfälle |
|---|---|
| Anmeldung/Profile | Ersteinrichtung ohne Internet, falsches Passwort, abgelaufene Sitzung, Wechsel zwischen 2 Profilen/Servern, Zurück und erneute Anmeldung. |
| Startseite | Startlogo, Hero mit langen Titeln und fehlendem Logo/Poster, jede Palette, lange Medienreihen, Top 10, Weiterschauen vor/nach Playback. |
| Bibliothek | Filme/Serien/Anime/Anime Filme/Cartoons/Animation/Sammlungen, alle Seiten, Genres, fehlende Bibliothek, leere Liste, Fehler/Wiederholung, 1000+ Folgen, Staffel 0/1 und Staffelwechsel. |
| Suche | 3 Zeichen, schnelles Tippen/Back, Personen, Genre/Kategorie, lange Suchhistorie, Tastatur öffnen/schließen. |
| Details | Sehr lange Titel/Beschreibungen, ähnliche Titel, Cast, Favoriten, Fokus und Scrollposition vor/nach Player. |
| Player | Film/Serie/Anime, Direct Play und Transcoding, Start und Resume, 1s-Laufleiste, ±15s-Tasten, schnelles wiederholtes Spulen, Pausieren, echte Streamunterbrechung, Qualitätswechsel, Standby, unterschiedliche Audio-/Untertitelspuren, manuelle Folgenwahl, Folgenende über Staffelgrenze. |
| Kapitel | Intro, Rückblick, Vorschau, Finale, Mid-/Post-Credit-Szenen, mehrere überlappende Segmente, fehlende Kapitel, mehrere Fassungen. Kein falscher Skip. |
| UI | 720p, 1080p und 4K auf realem TV; unterschiedliche Android-TV-Dichte/Schriftgröße, Overscan, Fernbedienung. Keine abgeschnittenen Steuerungen, Texte, Focus-Ringe; Player-Aktionen dürfen weder Zeit-/Transportleiste noch andere Aktionen überlagern. |
| Performance | Mindestens 30 Minuten Nutzung, schnelle Navigation, lange Serien, Offline-/Online-Wechsel, Speicher- und Frametime-Vergleich (PERFORMANCE.md). |

**Gate:** Erst wenn Build, Lint, Regressionen, Emulator-Berichte/Screenshots und reale TV-/Jellyfin-Abnahme bestanden sind, 6.2.7 als Stable freigeben. Der Emulator ist ein Android-Layout-/Media3-Test, kein Ersatz für die konkrete TV-Firmware, Hardwaredecoder, D-Pad und Jellyfin-Transcoding.
