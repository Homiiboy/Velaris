# Velaris Web & PWA

Installierbarer Jellyfin-Client für Desktop und Smartphone-Browser. **Version 4.5.0**. Die zuletzt bestätigte Stable-Basis ist [3.0.0](RELEASE_3.0.0.md).

## Unified Profiles

Kopfzeile und Profilauswahl zeigen das zentrale Jellyfin-Profilbild. Im Profileditor kann ein eigenes Bild hochgeladen werden. Ohne Serverbild bleibt der Initialbuchstabe sichtbar. Die Upload-Funktion benötigt passende Jellyfin-Rechte.

## Funktionen

- Responsive Oberfläche: Desktop-Kategorienavigation und mobile Bottom-Tabs.
- Jellyfin-Profile, Hero, Medienbibliotheken, Suche, Sammlungen und Favoriten.
- Weiterschauen, Detailseiten, Staffeln und Episoden.
- Vollständige paginierte Kataloge; Startseitenreihen bleiben bewusst begrenzt.
- Clean-Minimal-Player mit randlosen Steuerelementen, Intro-Skip und nächster Folge.
- Chromecast über Browser bzw. lokale Cast Bridge für iPhone/PWA.

## Installation mit Docker

Aus dem Repository auf dem Server:

```bash
cd apps/web
docker compose up -d --build
docker compose ps
```

Die Compose-Konfiguration startet Nginx und die Cast Bridge. Web lauscht auf `127.0.0.1:8088`; für andere Geräte wird ein geeigneter HTTPS-Reverse-Proxy benötigt.

Für private Tailscale-Nutzung auf demselben Host:

```bash
tailscale serve --bg 8088
tailscale serve status
```

Auf dem iPhone die HTTPS-Adresse in Safari öffnen → Teilen → Zum Home-Bildschirm → Als Web-App öffnen. Jellyfin benötigt ebenfalls eine erreichbare HTTPS-URL und passende CORS-Freigaben. Keine öffentliche Funnel-Freigabe erforderlich.

[ZimaOS-App-Verwaltung](../../zimaos/README.md)

## Chromecast

Die lokale Cast Bridge nutzt das Host-Netz für mDNS-Erkennung und wird über den Nginx-Proxy unter `/api/cast/` angesprochen. Safari/iOS benötigt diesen Pfad, da das Google Cast Web Sender SDK dort nicht verfügbar ist.

Beim Wechsel vom lokalen Player wird die aktuelle Position an die Bridge
übergeben und die lokale Wiedergabe pausiert. Die Bridge versucht nach einem
kurzen Transportabbruch bis zu 90 Sekunden lang, sich mit der bestehenden
Empfängersitzung zu verbinden. Ein ausdrücklich getrennter Chromecast kann
nach erneuter Medienauswahl an der gespeicherten Position fortgesetzt werden.

Bei HLS wird nach einer Pause ein neuer Jellyfin-Stream mit H.264/AAC
angefordert. Das kann auf dem Jellyfin-Server zusätzliche Rechenleistung und
eine kurze Ladezeit verursachen. Die tatsächliche Bild-/Tonsynchronität muss
mit dem jeweiligen Chromecast und den betroffenen Medien geprüft werden.
Die Bridge bereinigt alte Transcodings gezielt über die PlaySessionId.

Bei Bedarf in `apps/web/.env` die vom Chromecast erreichbare Jellyfin-LAN-Adresse setzen:

```dotenv
JELLYFIN_CAST_URL=http://192.168.1.50:8096
# Optional bei Problemen mit mDNS:
# CAST_KNOWN_HOSTS=192.168.1.60
```

Beispieladressen an das eigene Netzwerk anpassen. Die Bridge prüft Jellyfin-Zugangstokens; Port 8766 nicht öffentlich freigeben. Der Empfänger muss den Stream selbst erreichen können – er übernimmt keine Tailscale-Verbindung des Smartphones.

```bash
docker compose logs --tail 80 velaris-cast-bridge
```

Für die Prüfung am Gerät einen Film mit HLS-Transcoding starten, pausieren,
fortsetzen und anschließend bei getrenntem Smartphone erneut verbinden.
Danach Bild/Ton und die angezeigte Position prüfen. Dasselbe mit einem
direkt abspielbaren MP4 und nach einem expliziten Trennen testen.

## Aktualisierung

Aus dem Repository-Stamm:

```bash
git pull origin main
cd apps/web
docker compose up -d --build
```

Der Service Worker erhält bei Updates eine neue Cachekennung. Die statische Oberfläche wird gecached, keine Videos oder privaten Metadaten.

## Entwicklung und Sicherheit

Lokaler UI-Test aus `apps/web`: `python3 -m http.server 8080`. Für vollständige PWA-/Cast-Tests Docker und HTTPS verwenden.

Safari nutzt natives HLS, andere Browser hls.js 1.7.3. Jellyfin entscheidet über Direct Play und Transcoding. Sitzungs-Tokens liegen im lokalen Browserspeicher; Passwörter werden nicht gespeichert. Nur vertrauenswürdige Geräte und HTTPS nutzen. Offline-Streaming ist nicht implementiert.

4.5.0 ist der aktuelle Quellcode; Deployment und erneute Browser-/iPhone-/Chromecast-Abnahme stehen separat aus.

[Zur Projektübersicht](../../README.md)
