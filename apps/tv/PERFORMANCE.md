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
- **Nächster Schritt:** Geräte-Benchmarks, echte Recycler-basierte Reihenvirtualisierung (Alpha 1 baut die Reihen weiterhin als Views auf), Navigation und Speicherbedarf auf Low-End-Geräten prüfen.
- **Später:** Player-Preloading, Direct-Play-/Transcode-Diagnose und Steuerung der adaptiven Qualität; keine Änderungen an der geprüften Kapitel-/Skip-Logik in Alpha 1.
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

Unit-Tests: `TvPerformancePolicyTest`, bestehende `PlaybackSegmentPolicyTest`, `CreditChapterPolicyTest` und `TvLibraryPolicyTest`. CI kompiliert und prüft die APK; eine erfolgreiche CI ersetzt den Geräte-Test nicht.
