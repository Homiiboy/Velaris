#!/bin/bash
# Called by systemd for an explicitly matched USB partition, not by udev directly.
set -euo pipefail
name="$1"
[[ "$name" =~ ^[a-zA-Z0-9_-]+$ ]] || exit 1
dev="/dev/$name"
target="/media/velaris/$name"
case "${2:-start}" in
start)
  [[ -b "$dev" ]] || exit 1
  props=$(udevadm info --query=property --name="$dev")
  grep -qx 'ID_BUS=usb' <<<"$props" || exit 1
  grep -qx 'ID_FS_USAGE=filesystem' <<<"$props" || exit 1
  type=$(blkid -s TYPE -o value "$dev")
  mkdir -p "$target"
  if mountpoint -q "$target"; then exit 0; fi
  opts=ro,nodev,nosuid,noexec
  case "$type" in
    vfat|exfat|ntfs|ntfs3) opts="$opts,uid=$(id -u velaris),gid=$(id -g velaris),umask=022";;
    ext2) ;;
    ext3|ext4) opts="$opts,noload";;
    *) exit 1;;
  esac
  mount -t "$type" -o "$opts" "$dev" "$target"
  ;;
stop)
  if mountpoint -q "$target"; then umount -l "$target"; fi
  rmdir "$target" 2>/dev/null || true
  ;;
*) exit 2;;
esac
