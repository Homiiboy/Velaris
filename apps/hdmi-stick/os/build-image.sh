#!/bin/bash
# Provision a COPY of an official Raspberry Pi OS Lite arm64 raw image.
# Requires a native ARM64 Linux host, root, loop devices and working network.
set -euo pipefail
[[ $EUID -eq 0 ]] || exit 1
[[ $(uname -m) == aarch64 ]] || { echo "Use an ARM64 Linux build host"; exit 2; }
src=$(realpath "${1:?input Raspberry Pi OS Lite .img}")
out=$(realpath -m "${2:?output .img}")
[[ -f "$src" && ! -e "$out" && "$src" != "$out" ]] || exit 2
repo=$(realpath "$(dirname "$0")/../../..")
cp --sparse=always "$src" "$out"
truncate -s +3G "$out"
loop=""
root=$(mktemp -d)
cleanup() {
  if mountpoint -q "$root"; then umount -R "$root" || return 1; fi
  if [[ -n "$loop" ]]; then losetup -d "$loop" || return 1; fi
  rmdir "$root"
}
trap cleanup EXIT
loop=$(losetup --find --show --partscan "$out")
# Official Pi OS layout: FAT boot partition 1, ext4 root partition 2.
parted -s "$loop" resizepart 2 100%
partprobe "$loop"
udevadm settle
e2fsck -pf "${loop}p2" || [[ $? == 1 ]]
resize2fs "${loop}p2"
mount "${loop}p2" "$root"
mount "${loop}p1" "$root/boot/firmware"
for dir in dev proc sys; do
  mount --rbind "/$dir" "$root/$dir"
  mount --make-rslave "$root/$dir"
done
mkdir -p "$root/tmp/velaris-build"
mkdir -p "$root/tmp/velaris-build/apps/tv/app/src/main/res"
cp -a "$repo/apps/hdmi-stick" "$root/tmp/velaris-build/apps/"
cp -a "$repo/apps/tv/app/src/main/res/drawable" "$root/tmp/velaris-build/apps/tv/app/src/main/res/"
cp -a "$repo/packages/velaris-design" "$root/tmp/velaris-build/"
mkdir -p "$root/tmp/velaris-build/packages"
mv "$root/tmp/velaris-build/velaris-design" "$root/tmp/velaris-build/packages/"
mkdir -p "$root/tmp/velaris-build/assets/logos"
cp "$repo/assets/logos/NewAppIcon.png" "$root/tmp/velaris-build/assets/logos/"
# Prevent package post-install scripts starting services on the build host.
[[ ! -e "$root/usr/sbin/policy-rc.d" ]] || { echo "Existing policy-rc.d; abort"; exit 2; }
printf '#!/bin/sh\nexit 101\n' > "$root/usr/sbin/policy-rc.d"
chmod 755 "$root/usr/sbin/policy-rc.d"
chroot "$root" /bin/bash /tmp/velaris-build/apps/hdmi-stick/os/install-os.sh --dedicated-system
rm -f "$root/usr/sbin/policy-rc.d"
rm -rf "$root/tmp/velaris-build"
sync
cleanup
trap - EXIT
sha256sum "$out" > "$out.sha256"
echo "Image prepared; physical boot verification still required."
