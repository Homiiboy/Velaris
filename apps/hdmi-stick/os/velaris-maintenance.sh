#!/bin/bash
# Administrator-only offline update/rollback. Bundles must be locally trusted.
set -euo pipefail
[[ $EUID -eq 0 ]] || exit 1
base=/opt/velaris
exec 9>/run/lock/velaris-maintenance.lock
flock -n 9 || exit 1
switch() {
  [[ -f "$1/velaris.py" ]] || exit 1
  ln -sfn "$1" "$base/.current-new"
  mv -Tf "$base/.current-new" "$base/current"
}
case "${1:-}" in
 update)
  src=$(realpath "${2:?trusted release directory required}")
  version="${3:?version required}"
  [[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+([-a-zA-Z0-9.]*)$ ]] || exit 2
  dest="$base/releases/$version"
  [[ ! -e "$dest" ]] || exit 2
  stage=$(mktemp -d "$base/releases/.stage.XXXXXX")
  trap 'rm -rf -- "$stage"' EXIT
  for f in velaris.py library.py metadata.py profiles.py devices.py remote.py keyboard.py player.py player.lua brand.json; do
    install -m 644 "$src/$f" "$stage/$f"
  done
  if [[ -f "$src/VERSION" ]]; then
    [[ $(cat "$src/VERSION") == "$version" ]] || exit 2
  fi
  printf '%s\n' "$version" > "$stage/VERSION"
  chmod 644 "$stage/VERSION"
  install -d "$stage/avatars"
  for f in velaris_avatar_red velaris_avatar_blue avatar_seal_white avatar_seal_gray; do
    install -m 644 "$src/avatars/$f.png" "$stage/avatars/"
  done
  python3 -m py_compile "$stage/"*.py
  chmod 755 "$stage"
  mv "$stage" "$dest"
  systemctl stop velaris-kiosk
  readlink -f "$base/current" > "$base/previous"
  switch "$dest"
  systemctl start velaris-kiosk
  ;;
 rollback)
  previous=$(cat "$base/previous")
  [[ "$previous" == "$base/releases/"* ]] || exit 1
  systemctl stop velaris-kiosk
  switch "$previous"
  systemctl start velaris-kiosk
  ;;
 factory)
  systemctl stop velaris-kiosk
  switch "$base/releases/factory"
  systemctl start velaris-kiosk
  ;;
 recovery)
  touch /boot/firmware/velaris-recovery
  systemctl stop velaris-kiosk
  systemctl start getty@tty1.service
  ;;
 resume)
  rm -f /boot/firmware/velaris-recovery
  systemctl stop getty@tty1.service
  systemctl start velaris-kiosk
  ;;
 *) echo "Usage: velaris-maintenance update DIR VERSION | rollback | factory | recovery | resume"; exit 2;;
esac
