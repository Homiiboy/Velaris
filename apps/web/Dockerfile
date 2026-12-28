FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY palette-data.js appearance.js cinema.css index.html startup-intro.js style.css desktop-player44.js fullscreen-controls.js main.js player9.js player9-classic.js catalog.js cast9.js cast-bridge.js youtube.js manifest.webmanifest VelarisIcon.png sw.js /usr/share/nginx/html/
COPY avatars/ /usr/share/nginx/html/avatars/
EXPOSE 80
HEALTHCHECK --interval=30s --timeout=3s CMD wget -q -O /dev/null http://127.0.0.1/ || exit 1