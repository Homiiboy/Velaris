# Velaris 5.1 – Performance Engine

## Code-Audit der TV-App 5.0.2

Vorheriger Stand: `def76920a09352b4fb52bae5a5ef7c5079beab4d`.

| Beobachtung im Code | Risiko | Alpha 1 |
| --- | --- | --- |
| Koordinator wartet im selben Threadpool auf verschachtelte Futures | Blockierende Worker, vollständiges Warten auf langsame Empfehlungen | Drei separate Home-Worker, keine synchronen joins |
| Vorläufige Startseite wird vollständig entfernt und erneut aufgebaut | Fokusverlust, doppelte Bildanforderungen, Layoutspitzen | Ein Shell-Aufbau; unveränderte Reihen mit selbstständigen Ergebnissen |
| Alle Poster beim Erstellen einer Reihe werden sofort angefordert | Unnötige Netzwerk-/Decode-Last und lange Warteschlangen | Viewport mit halbem Bildschirm Vorlauf, sichtbare Bilder zuerst, max. neun ausstehende Requests |
| Bildcache-Key ohne Server-/Profilzuordnung | Veraltetes oder falsches Artwork nach Profilwechsel | Hash über Server, Nutzer und Sitzung, Bild-ID/Typ/Größe/Qualität |
| Keine Begrenzung des bestehenden Bild-Plattencaches | Unkontrollierter Speicherverbrauch | Zielbudget 160 MiB, Alter 7 Tage, periodische Bereinigung; kurzzeitig laufende Downloads zusätzlich |
| Mehrere große Bitmaps auch für kleine Karten | RAM- und Decode-Kosten | Breitenstufen, max. 1920px Anforderungsbreite, Decode-Sampling über 4 MP |
| Aktualisierung bei Rückkehr | Wiederholte Datenabfragen | Kurzzeitcache 60 s für sechs ausgewählte Katalogabfragen; Weiterschauen/My List/Replay/Similar immer live |

## Status

- **Alpha 1 (TV):** Code-Audit, Zeitmesspunkte, unabhängige Reihen, per-Frame-Aufbau, Skeleton-Platzhalter, Profil- und Sitzungsgrenzen, Metadaten-Kurzzeitcache, Lazy Artwork, begrenzte Vorab-Ladevorgänge. Bereits bestehende Bild- und Startanimation respektiert.
- **Alpha 2 (TV):** Native horizontale RecyclerView-Rails, vertikale Viewport-Virtualisierung mit festen Slot-Höhen und Hysterese; auch Bibliotheksraster und Episodenlisten. Nur der sichtbare/nahe Bereich wird montiert, weiter entfernte Karten werden entfernt. Fokusierte Slots bleiben montiert, beim Rücksprung wird die Medien-ID statt einer alten Karteninstanz fokussiert. Die Paginierung der Bibliothek bleibt erhalten.
- **Alpha 2 (Player):** Nach 650 ms Fokus auf einer startbaren Wiedergabeaktion oder bei aktiver, ausreichend gepufferter Wiedergabe kurz vor der nächsten Folge wird optional `PlaybackInfo` mit `IsPlayback=false`, `AutoOpenLiveStream=false` und ohne Transcoding angefragt. Nur bestätigte progressive MP4/M4V/MOV-Direct-Play-Quellen werden mit bis zu 2 MiB vorgepuffert. Kein zweiter Player, keine vorzeitigen Playing/Progress-Meldungen. Bei tatsächlicher Wiedergabe muss die erneut ausgehandelte Quelle samt URL, Session, Qualität und Startposition übereinstimmen; abgelaufene und nicht abgeschlossene Tickets werden verworfen. 12 MiB LRU-Cache; Wiedergabecache ist nur lesend. Bei getaktetem Netz, Low-RAM-Geräten, Resume-Positionen oder Transcoding erfolgt keine spekulative Videoübertragung.
- **Alpha 3 (Player):** Native Laufleiste mit D-Pad-Fokus und 1.000-ms-Tastenschritten; 15.000-ms-Sprünge für sichtbare und Hardware-Tasten. Während manueller Zeitwahl werden automatische Segmententscheidungen ausgesetzt. Keine Änderung der Quelle oder des Preload-Caches.
- **Nächster Schritt:** Geräte-Benchmarks, D-Pad-Navigation und Speicherbedarf auf Low-End-Geräten, Direct-Play-/Transcode-Diagnose und adaptive Qualität prüfen. Die geprüfte Kapitel-/Skip-Logik ist weiterhin aktiv.
- **Anschließend:** Übertragung auf Web/PWA und Smartphone, mit plattformspezifischen Messungen. Keine Änderung der Jellyfin-Serverkonfiguration erforderlich.

## Reproduzierbarer Geräte-Test

Keine gemessenen Geschwindigkeitsgewinne ohne echte Hardware angeben. Auf dem gleichen Fernseher mit gleicher Jellyfin-Bibliothek, Profil, Netzwerkverbindung und Animationseinstellung zuerst 5.0.2 und dann Alpha 1 getrennt prüfen. Die ursprüngliche Version hat noch keine `VelarisPerf`-Home-Metriken; dort Zeit bis sichtbares erstes Medium und D-Pad-Latenz per Bildschirmaufnahme messen. Mindestens fünf kalte und fünf warme Starts, Median und langsamsten Lauf notieren.

```bash
adb logcat -c
adb shell am force-stop com.novarion.velaristv
adb shell monkey -p com.novarion.velaristv 1
# Profil auswählen, auf Home wechseln, navigieren und zurückkehren:
adb logcat -d -s VelarisPerf:I
adb shell dumpsys gfxinfo com.novarion.velaristv
adb shell dumpsys meminfo com.novarion.velaristv
```

`VelarisPerf` misst ab Start des Home-Ladevorgangs: erste nutzbare Reihe/Hero, erste Hero-Anzeige, einzelne Query-Rückkehr bzw. Cache-Treffer und fertige Reihen. Das ist keine Messung des kompletten App-Starts oder des ersten dekodierten Poster-Bildes.

Abnahmefälle:
- langsame oder fehlerhafte Empfehlung blockiert keine verfügbaren Reihen;
- Wechsel des Profils oder einer Kategorie verhindert verspätete Updates der alten Startseite;
- beim Scrollen nach rechts/unten erscheinen Poster ohne Fokusverlust;
- bei Rückkehr zur Startseite unveränderte Bibliothek und korrekter Wiedergabefortschritt;
- keine Abstriche an Cinema-Paletten, Kapitel-/Mid-/Post-Credit-Funktionen und Fernbedienungsnavigation;
- RAM- und Framezeiten vor/nach mehreren Minuten Navigation vergleichen.

Zusätzlich in Alpha 2: `VelarisPerf` protokolliert `preload ready bytes`, `preload hit` und `player first_frame` (Zeit ab tatsächlichem Prepare-Aufruf bis zum ersten dargestellten Frame). Prüfe einen kompatiblen Direct-Play-Film mit längerem Fokus auf Abspielen, unmittelbaren Klick ohne Cache, Fortsetzen, HLS/Transcoding, Qualitätswechsel, und automatischen/manuellen Folgenwechsel. Kein Jellyfin-Fortschritt beim reinen Fokussieren; Fokus per D-Pad muss auch an Recycler-Grenzen funktionieren. Auf Low-RAM- oder getakteten Netzen darf kein Preload starten.

Unit-Tests: `TvAlpha2PolicyTest`, `TvPerformancePolicyTest`, bestehende `PlaybackSegmentPolicyTest`, `CreditChapterPolicyTest` und `TvLibraryPolicyTest`. CI kompiliert und prüft die APK; eine erfolgreiche CI ersetzt den Geräte-Test nicht.

Zusätzlich in Alpha 3: Bei einem Film und einer Folge (Direct Play und seekbares HLS) die Laufleiste mit Pfeil nach unten fokussieren, mit Links/Rechts einzelne Sekunden und gehaltene Tasten prüfen; an Beginn/Ende bleibt der Fokus auf der Leiste. Mit Pfeil nach oben zurück zu Play/Pause, separate ±15s-Tasten und Fernbedienungstasten prüfen. Während Intro, Vorschau und Credit-Szenen darf die manuelle Zeitwahl nicht durch automatische Aktionen unterbrochen werden. Bei nicht seekbaren Streams keine unwirksamen Sprünge auslösen.


## Alpha 4 – Wiedergabeposition und Synchronisation

Die Fehlerpfade aus Alpha 3 (fehlende periodische Fortschrittsmeldungen, Abbruch des Netzwerk-Workers beim Schließen, Positionsverlust bei Stream-Fallback) werden separat von UI und Preloading behandelt. Media3 erhält die absolute Startposition gemeinsam mit der Medienquelle. Kompatible VOD-HLS-Streams behalten die vollständige Zeitachse. Erst bestätigte Positionen werden gemeldet.

Geräte-Regression: Folge mindestens zwei Minuten abspielen, zurückgehen, erneut aus „Weiterschauen“ öffnen; mehrfach +15/-15 und sekundenweise Laufleiste testen. Während eines Seeks schließen, Qualität umstellen, Streamfehler provozieren, App verlassen und erneut öffnen. Direct Play/Transcoding getrennt prüfen; bewusst auf null spulen und sicherstellen, dass ein Profilwechsel keine fremde Position übernimmt. Kapitelaktionen und nächste Folge müssen bei unbestätigter Position warten. Kein Neustart und keine Fortschrittsmeldung bei einem bloßen Preload.


## 6.2.2 – Seek-Latenz und Fokus

Die Fokusnavigation führt auch ohne vorherige Sprung-Aktion von der Wiedergabe und von der mittleren Transportreihe zur nativen Laufleiste. Media3 hält 30 Sekunden Rücklauf- und bis zu 60 Sekunden Vorlaufpuffer (Low-RAM: 20/40 Sekunden); Wiedergabestart-/Rebuffer-Schwellen 1/1,5 Sekunden. Die Standard-Byte-Grenzen von Media3 bleiben aktiv. Kompatibles H.264-Matroska kann ohne Transcoding abgespielt werden, wenn Jellyfin Direct Play bestätigt. Seek-Ziele bleiben exakt; der Positionsschutz bleibt aktiv. `VelarisPerf: seek ready …ms` protokolliert die bestätigte lokale Seek-Latenz. Die Geräteabnahme muss Direct Play, HLS, ±15s innerhalb und außerhalb des Puffers sowie die konkrete Netz-/Transcoding-Latenz getrennt bewerten.


## 6.2.3 – Native Wiedergabe wie 5.0.0

Vergleich mit Git-Stand `8abc5e1`: Standard-LoadControl und Startreihenfolge sind wiederhergestellt. Die 6.2.2-spezifischen Puffergrößen gelten nicht mehr. Die Positionsbeobachtung startet bei normaler Pufferung keine Streams neu. Native Seek-Adjustments und kleine Zeitabweichungen werden bestätigt; nur eine dauerhaft falsche, bereitstehende Position kann einmal im selben Player korrigiert werden. Jellyfin-Fallback ist auf tatsächliche PlaybackException-Ereignisse beschränkt. Weiterhin bleiben Fokus, 1s-/15s-Schritte, Kapitel, Preload und synchronisierter Fortschritt erhalten. Physische MP4-/HLS-Abnahme und reale Seek-Latenzen bleiben offen.

## 6.2.4 – Spulbarer Server-Stream als gezielte Ausweichlösung

Native MP4/MKV-Seeks bleiben unverändert. Nur bei einer stabil nicht spulbaren endlichen Direct-Play-Timeline oder einem nach nativer Korrektur belegten Positionsfehler wird einmal ein HLS-Stream derselben Medienquelle mit erlaubtem Stream-Copy angefordert. Das kann einmalig zusätzliche Ladezeit verursachen; nach dem Wechsel nutzt die Laufleiste wieder native Media3-Seeks. Die tatsächliche Server- und TV-Latenz muss am Gerät gemessen werden.

## 6.2.5 – Passive Checkpoints statt erzwungener Positionskorrekturen

Media3 übernimmt alle normalen Seek-/Resume-Operationen und die UI verwendet die tatsächliche native Position. Der passive Checkpoint-Filter schützt ausschließlich Fortschrittsmeldungen. Auch bei einer dauerhaft unbestätigten Position besitzt er keinen Pfad zur Pause, zum erneuten Seek, zum Streamwechsel oder zur Fehlermeldung. Der unabhängige Fallback für tatsächlich nicht spulbare endliche Quellen bleibt bestehen; reale Decoder-/HTTP-Fehler werden wie bisher behandelt. Die neue Instrumentation prüft eine unbestätigte Fortschrittsposition während echter MP4-Wiedergabe sowie einen nachfolgenden nativen Sprung.
