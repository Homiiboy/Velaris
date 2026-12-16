#!/bin/bash
# Run only inside a dedicated Raspberry Pi OS Lite installation or image chroot.
set -euo pipefail
[[ $EUID -eq 0 ]] || { echo "Run as root"; exit 1; }
[[ "${1:-}" == "--dedicated-system" ]] || { echo "Requires --dedicated-system"; exit 2; }
cd "$(dirname "$0")/.."
export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y --no-install-recommends xserver-xorg xinit x11-xserver-utils openbox unclutter python3 python3-tk python3-pil.imagetk mpv cec-utils exfatprogs ntfs-3g plymouth plymouth-themes fonts-dejavu-core libpam-systemd dbus-user-session
id velaris >/dev/null 2>&1 || useradd -m -s /bin/bash velaris
for group in video render audio input; do
  getent group "$group" >/dev/null && usermod -aG "$group" velaris || true
done
install -d /opt/velaris/releases/factory /media/velaris /etc/velaris
# Kiosk account has no password login; recovery requires a separate administrator.
passwd -l velaris
install -d /etc/X11
printf 'allowed_users=console\nneeds_root_rights=auto\n' > /etc/X11/Xwrapper.config
install -m 644 velaris.py library.py metadata.py profiles.py devices.py remote.py keyboard.py player.py player.lua VERSION /opt/velaris/releases/factory/
install -m 644 ../../packages/velaris-design/brand.json /opt/velaris/releases/factory/
install -d /opt/velaris/releases/factory/avatars
for avatar in velaris_avatar_red velaris_avatar_blue avatar_seal_white avatar_seal_gray; do
  install -m 644 "../tv/app/src/main/res/drawable/$avatar.png" /opt/velaris/releases/factory/avatars/
done
if [[ ! -e /opt/velaris/current ]]; then
  ln -sfn /opt/velaris/releases/factory /opt/velaris/current
fi
install -m 755 os/kiosk-session.sh os/usb-mount.sh /opt/velaris/
install -m 755 os/velaris-maintenance.sh /usr/local/sbin/velaris-maintenance
install -m 644 os/velaris-kiosk.service os/velaris-usb@.service /etc/systemd/system/
install -m 644 os/99-velaris-usb.rules /etc/udev/rules.d/
install -d /usr/share/plymouth/themes/velaris
install -m 644 os/velaris.plymouth os/velaris.script /usr/share/plymouth/themes/velaris/
install -m 644 ../../assets/logos/NewAppIcon.png /usr/share/plymouth/themes/velaris/logo.png
plymouth-set-default-theme velaris
boot=/boot/firmware
if [[ -f "$boot/cmdline.txt" ]]; then
  grep -qw splash "$boot/cmdline.txt" || sed -i 's/$/ quiet splash plymouth.ignore-serial-consoles/' "$boot/cmdline.txt"
fi
update-initramfs -u -k all
systemctl enable velaris-kiosk.service
systemctl disable getty@tty1.service || true
systemctl set-default multi-user.target
systemctl enable getty@tty2.service
echo "Velaris OS provisioning complete. Reboot on target hardware."
