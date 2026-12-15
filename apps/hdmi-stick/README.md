# Velaris HDMI

Independent Linux HDMI media appliance prototype. No installation on the television, Jellyfin or network required for playback. Unlike a passive USB stick, it requires a powered computer.

## Prototype hardware
Use a Raspberry Pi 4/5 or a Debian-based mini PC with a desktop session, HDMI, a suitable power supply, USB storage and a USB keyboard or remote that emits arrow/Enter/Escape keys. A custom compact enclosure and hardware selection are not finalized. HDMI-CEC and 4K decoding must be validated on the selected hardware.

## Install
On Debian-based desktop Linux with Python 3.10+ as the regular desktop user:
```sh
bash install.sh
~/.local/bin/velaris-hdmi
```
The installer downloads dependencies once and registers desktop autostart. Enable desktop automatic login in the OS separately if unattended startup is desired. The desktop must mount removable drives; use the USB refresh button to rescan. For a manually mounted drive launch with `VELARIS_MEDIA_ROOT=/path/to/drive ~/.local/bin/velaris-hdmi`.

Place media in Movies, Series, Anime, Anime Movies, Cartoons or Animation at the drive root or inside Velaris/. Optional poster.jpg / poster.png / folder.jpg alongside videos. Use arrows, Enter, Escape, F11, Ctrl+Q. mpv handles playback; q returns to the library. USB removal during playback is not yet handled explicitly.

## Next stages
- Validate boot, removable-drive mounting, playback and navigation on target board.
- Add background scanning/hotplug and a proper TV layout with hero rails and grouped episodes.
- Share design tokens with Velaris TV/Web.
- Add HDMI-CEC remote mapping and reliable fullscreen player return.
- Build a flashable OS image with recovery and update workflow.

No hardware purchase, physical test, disk image or packaged appliance is included in this prototype.

## Phase 1 verification
Run from this directory:
```sh
python3 -m unittest -v test_library.py
python3 -m py_compile library.py velaris.py
bash -n install.sh
```
The catalog scanner runs in a worker thread. Playback returns focus to the previous control and reports nonzero mpv exits. Tests cover categories, artwork inheritance, missing and empty drives, deduplication and symlinks. Physical hardware, desktop autostart and actual codec playback still require validation. Automatic hotplug remains a later phase.
