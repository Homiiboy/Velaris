#!/usr/bin/env bash
set -euo pipefail
if [[ $EUID -eq 0 ]]; then
  echo "Run as your regular desktop user, not root." >&2
  exit 1
fi
cd -- "$(dirname -- "$0")"
sudo apt-get update
sudo apt-get install -y python3 python3-tk python3-pil.imagetk mpv
# Optional hardware support; USB keyboard remains usable if unavailable.
sudo apt-get install -y cec-utils || echo 'CEC unavailable; continuing with keyboard support.'
target="$HOME/.local/share/velaris-hdmi"
mkdir -p "$target" "$HOME/.config/autostart" "$HOME/.local/bin"
install -m 644 velaris.py library.py metadata.py profiles.py devices.py remote.py keyboard.py player.py player.lua VERSION "$target/"
install -m 644 ../../packages/velaris-design/brand.json "$target/brand.json"
install -m 644 VelarisIcon.png "$target/VelarisIcon.png"
mkdir -p "$target/avatars"
for avatar in velaris_avatar_red velaris_avatar_blue avatar_seal_white avatar_seal_gray; do
  install -m 644 "../tv/app/src/main/res/drawable/$avatar.png" "$target/avatars/"
done
cat > "$HOME/.local/bin/velaris-hdmi" <<'EOF'
#!/bin/sh
exec python3 "$HOME/.local/share/velaris-hdmi/velaris.py"
EOF
chmod +x "$HOME/.local/bin/velaris-hdmi"
mkdir -p "$HOME/.local/share/icons/hicolor/512x512/apps"
install -m 644 VelarisIcon.png "$HOME/.local/share/icons/hicolor/512x512/apps/velaris-hdmi.png"
cat > "$HOME/.config/autostart/velaris-hdmi.desktop" <<'EOF'
[Desktop Entry]
Type=Application
Name=Velaris HDMI
Icon=velaris-hdmi
Exec=sh -c "exec ~/.local/bin/velaris-hdmi"
Terminal=false
EOF
echo "Installed. Start with ~/.local/bin/velaris-hdmi or log in again."
