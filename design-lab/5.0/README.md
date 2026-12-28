# Velaris Cinema Design Lab — 5.0

Eigenständiger Designprototyp aus der Analyse der 46 Browser-UI-Scans. Keine Streamingplattform wird visuell kopiert. Abgenommene Designreferenz; dieser Ordner enthält nur die eigenständige Demo.

## Vorschau

Statische App, kein Backend. `index.html` kann im Browser geöffnet werden. Über die obere Leiste werden Gerät und vollständige Farbpalette gewechselt; das Designsystem bietet JSON- und CSS-Token-Export.

## Komponenten

- Desktop-Navigation, Smartphone-Vorschau mit eigener Scrollfläche und permanenter Bottom-Navigation, TV-Ansicht mit Pfeiltasten und Enter. Esc simuliert Zurück.
- Eigenständige Hero-Fläche, 16:9-Weitersehen und 2:3-Poster, Medien-/Genre-Suche, Detailseiten, Staffel- und Folgenwahl, lokale Merkliste.
- Profile (maximal fünf), Theme, OLED-Modus und Fortschritt lokal im Browser. Die Daten sind fiktiv; kein Login und keine Verbindung zu Jellyfin / Chromecast.
- Player-Simulation ohne Video oder Ton. Audio- und Untertitelwahl, Zeitleiste, nächstes Episodenmenü und Autohide dienen zum UI-Test. TV ist eine browserbasierte Simulation und kein nativer Android-TV-Build.
- `tokens.css`: Semantische Farbwerte, Text, Akzente, Abstände, Radien, Fokus und Bewegung. `app.js`: geräteabhängiges Layout und Interaktionen. Native dp/sp, Kontraste im echten Bildkontext, Fokuswege sowie tatsächliche Wiedergabe auf Geräten separat testen.
- Hero und Film-Motive wurden eigens für die fiktiven Titel generiert; keinerlei Streaming-Material oder extrahierter proprietärer Quellcode wird verwendet.
