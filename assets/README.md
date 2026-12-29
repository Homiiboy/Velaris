# Gemeinsame Velaris-Assets

<p align="center">
  <img src="../assets/logos/VelarisWordmark.svg" alt="Velaris – Cinema" width="480" />
</p>

Zentraler Ablageort für Velaris-Branding und gemeinsame App-Grafiken.

| Datei | Verwendung |
| --- | --- |
| [Cinema-Wortmarke](logos/VelarisWordmark.svg) | Neuer bunter Schriftzug für Dokumentation, aus den Farben des Cinema-Designsystems 5.0 |
| [Velaris App-Icon](logos/VelarisIcon.png) | Quadratisches Icon für Launcher, PWA, ZimaOS und bestehende Clients |

| Ordner | Inhalt |
| --- | --- |
| `logos/` | Cinema-Wortmarke und quadratisches App-Icon |
| `banners/` | TV-Banner und weitere breite Grafiken |
| `avatars/` | Profilbilder und Avatare |

Auf GitHub den passenden Ordner öffnen und **Add file → Upload files** auswählen. Verwende eindeutige Dateinamen, zum Beispiel `VelarisLogo.png` oder `VelarisBannerTV.png`.

Neue Dateien werden nicht automatisch in die Apps übernommen. `scripts/asset-map.json` enthält die Zuordnung der zentralen PNG-Assets, `node scripts/check-unified.cjs` prüft die Kopien. Die neue Wortmarke ist ein Dokumentationsasset; die produktiven Cinema-Clients rendern sie aus den gemeinsamen Farbwerten.
