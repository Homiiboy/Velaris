# Gemeinsames Velaris-Design · Cinema 5.0

<p align="center">
  <img src="../../assets/logos/VelarisWordmark.svg" alt="Velaris – Cinema" width="480" />
</p>

`brand.json` ist die einzige Quelle für gemeinsame Farben, Navigationsnamen, Startseitenreihen, Profilgrenze und Avatar-Reihenfolge. Die fünf semantischen Farbpaletten, Akzentoptionen, OLED-Einstellung und das Farbspektrum der Cinema-Wortmarke werden ebenfalls zentral definiert.

- **Smartphone:** `apps/mobile/src/theme.ts` importiert dieses JSON.
- **Android TV:** Gradle nimmt diesen Ordner als Android-Asset-Quelle auf; `VelarisDesign.kt` liest dieselbe Datei beim Start.
- **Web/PWA:** `scripts/sync-palettes.cjs` erzeugt `apps/web/palette-data.js` aus der gemeinsamen Quelle; `apps/web/cinema.css` setzt den visuellen Stil um.
- **Avatare und Icons:** Die Originale liegen in `assets/`; `node scripts/check-unified.cjs` prüft bytegleiche Kopien.

Plattformspezifisch bleiben die Bedienung (Touch vs. D-Pad), Player, Cast und lokale Downloads. Benutzerprofile repräsentieren echte Jellyfin-Konten. Tokens bleiben gerätespezifisch gespeichert; Medienstatus synchronisiert Jellyfin.
