# Velaris HDMI Stick 1.0.0

<p align="center">
  <img src="../../assets/logos/VelarisWordmark.svg" alt="Velaris – Cinema" width="480" />
</p>

**Version 1.0.0 – Quellcode-Stand.** Die neue Cinema-Wortmarke dient hier der Projektdokumentation; der Stick nutzt weiter seine eigene Offline-Oberfläche. Die Version wird in `VERSION` geführt und bei Desktop-Installation, OS-Provisionierung und lokalen Releases übernommen. Software-Testlauf, Image-Erstellung und Hardwareabnahme stehen noch aus. Die Profile sind lokal und unabhängig vom Jellyfin-Profilbildsystem der vernetzten Velaris-Apps.

Independent Linux HDMI media appliance prototype. No installation on the television, Jellyfin or network required for playback. Unlike a passive USB stick, it requires a powered computer.

## Prototype hardware
Use a Raspberry Pi 4/5 or a Debian-based mini PC with a desktop session, HDMI, a suitable power supply, USB storage and a USB keyboard or remote that emits arrow/Enter/Escape keys. A custom compact enclosure and hardware selection are not finalized. HDMI-CEC and 4K decoding must be validated on the selected hardware.

## Install
On Debian-based desktop Linux with Python 3.10+ as the regular desktop user:
```sh
bash install.sh
~/.local/bin/velaris-hdmi
```
The installer downloads dependencies once and registers desktop autostart. Enable desktop automatic login in the OS separately if unattended startup is desired. The desktop must mount removable drives; Velaris detects mounted drives automatically. The USB refresh button remains available. For a manually mounted drive launch with `VELARIS_MEDIA_ROOT=/path/to/drive ~/.local/bin/velaris-hdmi`.

Place media in Movies, Series, Anime, Anime Movies, Cartoons or Animation at the drive root or inside Velaris/. Optional poster.jpg / poster.png / folder.jpg alongside videos. Use arrows, Enter, Escape, F11, Ctrl+Q. mpv handles playback; q returns to the library. Removing the active mounted drive stops the player and triggers a catalog refresh.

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
The catalog scanner runs in a worker thread. Playback returns focus to the previous control and reports nonzero mpv exits. Tests cover categories, artwork inheritance, missing and empty drives, deduplication and symlinks. Physical hardware, desktop autostart and actual codec playback still require validation. See phase 3 below for hotplug support.

## Phase 2 — shared TV design

The fullscreen UI now uses the shared Velaris brand.json, category accents, manually cycled hero artwork, horizontal paged poster rails and directional focus navigation. Add backdrop.jpg, backdrop.png, fanart.jpg or fanart.png alongside a movie or series poster; nested media inherit artwork. The installer copies the shared brand file from the monorepo. Test the UI at 720p and 1080p, check D-pad navigation across rails, missing artwork and playback return. No automatic hero rotation or HDMI-CEC integration yet. UI and hardware tests remain pending.

## Phase 3 — USB hotplug

Mounted drives under /media/<user> and /run/media/<user> are checked in a worker approximately every 1.5 seconds, with mount identities from Linux mountinfo to distinguish replacement drives. Multiple mounted drives are supported. Changes during a scan trigger a fresh scan; changes during playback are deferred unless the active drive disappears, in which case mpv is stopped. The desktop/OS remains responsible for mounting and filesystem support; no privileged auto-mounter or formatting is included. Manual refresh handles file additions to an already mounted drive.

Run: `python3 -m unittest -v test_library.py test_devices.py` and `python3 -m py_compile library.py devices.py velaris.py`. Hardware checks: attach two drives, remove one while browsing, swap drives with identical labels, remove the active drive during playback, and reconnect. Verify focus, catalog counts and no stale entries. Automated and physical testing remain pending unless separately run.

## Phase 4 — native Velaris player

MPV now loads player.lua instead of the default OSC. The overlay has transparent individual controls, progress and time, ±10-second seeking, play/pause, audio and subtitle selection, playback speed, episode selection and next episode. Controls hide after 10 seconds during playback; menus and pause keep them visible. Arrows navigate, Enter activates, Escape closes menu/overlay or exits when hidden, q saves position and exits. Mouse input is also supported. Episodes are queued in natural order within the same show folder and drive; movies play individually. MPV handles decoding and resume. HDMI-CEC, intro detection and hardware/codec validation are not included yet.

Run `python3 -m unittest -v test_library.py test_devices.py test_player.py`, `python3 -m py_compile *.py`, and `luac -p player.lua` if Lua is installed. Then verify actual MPV overlay rendering, audio/subtitle tracks, episode switching, auto-hide, resume and USB removal on target hardware. These tests have not yet been executed.

## Phase 5 — offline metadata and detail pages

Movie metadata: matching video.nfo or video.json, with movie.nfo and metadata.json as folder fallback. Series metadata: tvshow.nfo or metadata.json in the show folder; episode metadata: matching episode NFO/JSON. Supports title, plot, year, genres, rating, certification, runtime, cast and episode numbers, including selected Jellyfin JSON fields. Missing metadata falls back to filenames. Series cards are grouped by show directory; details include season selection and episode playback. No metadata downloads or remote requests. Run `python3 -m unittest discover -v` and `python3 -m py_compile *.py`. Test navigation, missing metadata, multiple drives and drive removal while viewing details. Runtime/UI testing remains pending.

## Phase 6 — local profiles

Startup profile picker supports up to five profiles, editing/deletion, favorites, per-episode history and manual seen flags. Profile data is stored under XDG_DATA_HOME (or ~/.local/share)/velaris-hdmi/profiles. MPV watch-later directories are isolated by profile; the Lua session journal records progress every two seconds and at end-file, and is imported on player exit. Favorites and history use volume UUID where available, with mount-path fallback. Only currently connected media appear in the UI. The profile picker reuses the original four TV APK PNG avatars. A remote-friendly name/avatar editor remains to be integrated. Native MPV resume may depend on mount path, and manual seen flags do not clear MPV resume files. Run python3 -m unittest discover -v, python3 -m py_compile *.py and luac -p player.lua. Verify profile switching, resume, EOF, episode transitions, unplugging and app restart on hardware. Tests have not been executed.

### Phase 6 profile design polish
The startup picker uses the TV APK's left profile rail, shared avatar PNGs, white focus outlines, and a right-hand local backdrop slideshow (up to seven titles, 8.5 seconds per slide). The installer copies the original assets from the TV app. Without local backdrops the right panel remains dark. The slideshow switches directly instead of Android's fade animation; native Tk widgets approximate the Android layout. No Jellyfin login is required. Visual and hardware verification remains pending.

## Phase 7 — TV visual parity pass

Larger cinematic hero with horizontal and bottom shading, quieter inactive navigation, larger poster cards with white focus borders, and horizontal detail actions. The existing profile picker and MPV overlay remain unchanged. Tkinter approximates Android rendering; exact visual parity, 720p/1080p layouts, D-pad focus and playback regression checks still require runtime testing. Run `python3 -m unittest discover -v` and `python3 -m py_compile *.py` before hardware validation.

## Phase 8 — performance pass

Library scanning is submitted before the loading view is rendered. The catalog is indexed by path and category, and media identity keys are memoized until the catalog or drives change. A Tk PhotoImage LRU cache uses an estimated 32 MiB pixel budget (not a total process memory limit), in addition to the bounded Pillow cache. Native Pillow gradient operations replace per-pixel Python loops. Mount changes invalidate artwork caches; normal refreshes retain unchanged images using file timestamps. The existing screen design and mpv player remain unchanged. The two-second startup target is not measured or guaranteed. Run `python3 -m unittest discover -v` and `python3 -m py_compile *.py`; benchmark cold startup, category navigation, memory and USB swaps on Raspberry Pi 4/5. Local validation was blocked by unavailable GitHub DNS in the execution environment.

## Phase 9 — incremental USB metadata import

The app rescans mounted media silently every 60 seconds when idle, in addition to mount-change detection and manual refresh. A disposable SQLite sidecar metadata cache under `$XDG_CACHE_HOME/velaris-hdmi/metadata-v1.sqlite` (default `~/.cache`) reuses parsed metadata based on file identity and stat timestamps; entries unused for 90 days are pruned. Directory traversal and artwork discovery still run on each scan; video files are not copied. Unchanged catalog results avoid rebuilding the UI. Episode names support S01E02, S01.E02 and 1x02. Cache failures fall back to ordinary parsing. Tests cover cache hits, sidecar changes/removal and episode patterns. Run `python3 -m unittest discover -v` and `python3 -m py_compile *.py`; runtime and physical USB validation remain pending.

## Phase 10 — offline discovery and artwork

Filename fallback titles remove common release tags; explicit metadata titles are preserved. Kodi-style video-name-poster, video-name-fanart and episode -thumb JPEG/PNG files are recognized. Search matches title, filename, cast and genres; genre and year filters can be combined in the current category. Missing artwork uses a cached branded text placeholder. Search/filter dialogs support the TV onscreen keyboard added in phase 11; actual video-frame thumbnails and a standalone PC metadata importer remain pending. Metadata cache schema filename is now metadata-v2.sqlite. Added tests for title cleanup, local artwork and search; execution and hardware UI verification remain pending.

## Phase 11 — optional HDMI-CEC and TV keyboard

The optional cec-client subprocess maps CEC user-control press messages to directional navigation, OK, back/home and playback actions. During playback commands use a private Unix-domain MPV IPC socket; no network listener. The installer attempts to install cec-utils, retaining keyboard input if unavailable. Set VELARIS_CEC=0 to disable the bridge; VELARIS_CEC_ACTIVE=1 opts into an active-source request when the CEC adapter reports readiness. Search and genre/year dialogs use a directional onscreen keyboard; profile editing now uses the directional keyboard and image-based avatar picker. CEC automatically retries adapter discovery/process reconnect with a 2–30 second backoff; VELARIS_CEC_ADAPTER can select an explicit adapter. Power commands support application-level standby and wake, with playback position saved on stop. F10 toggles standby as a keyboard fallback while the application has focus. This does not suspend or power off Linux; full hardware wake requires a powered, supported CEC adapter. TV-specific wake signals and physical interoperability remain unvalidated. Some televisions intercept Home or media keys; libCEC logs and permissions vary by adapter. Run `python3 -m unittest discover -v`, `python3 -m py_compile *.py`, and `bash -n install.sh`; test CEC on actual hardware. Tests have been added but not executed.

Phase 11 implementation is closed for the planned separate test run. Validate reconnect after adapter removal, TV standby/wake, playback resume, all remote keys, search and profile dialogs, and USB keyboard fallback on target hardware. Automated tests are also pending execution.

## Phase 12 — Velaris OS image provisioning

Target: Raspberry Pi 4/5, Raspberry Pi OS Lite ARM64 with the standard two-partition layout. The dedicated-system installer configures an unprivileged kiosk account, X11/Openbox, systemd restart, Plymouth logo and animation, and read-only USB filesystem mounting via udev/systemd. No graphical desktop is installed. CEC active-source requests default to enabled in the kiosk session.

On an ARM64 Linux build host with root, network, loop devices, parted and e2fsprogs, use an official uncompressed Pi OS Lite image as input:

```sh
sudo bash os/build-image.sh raspberry-pi-os-lite-arm64.img velaris-os.img
```

The builder copies the input image, expands the root partition by 3 GiB, provisions the copy, and writes a SHA-256 checksum. Use an expendable build host and verify the input image's origin and checksum first. The image must be flashed to a separate SD card; flashing erases that card. Alternatively, provision a dedicated installed Pi OS Lite system using `sudo bash os/install-os.sh --dedicated-system`. Configure a separate administrator account before deploying; the kiosk account has locked password login. Recovery requires that administrator and access to a local console. An empty file named velaris-recovery on the boot partition prevents kiosk startup.

Administrator commands: `sudo velaris-maintenance update DIR VERSION` (trusted local release directory containing application modules, brand.json and avatars), `rollback`, `factory`, `recovery`, and `resume`. This switches application releases, not the Linux base OS, and preserves profiles. No automatic online update, cryptographic release signing, or full OS A/B partition recovery is included.

The scripts and configuration are committed; no image has been built, flashed, or boot-tested in this session. Phase 13 must validate image creation, first boot, console recovery, USB mount/unmount for each filesystem, restart behavior, CEC and update/rollback. The actual boot splash and Pi 4/5 graphics/codec compatibility remain unverified.

### Phase 12 — final quality pass

Static review fixes: bounded episode pages (12 rows), profile/category filter reset, coalesced modal render retries, Unicode placeholder font, standby playback guards, 10-second player overlay timeout, cached volume identity lookup, safer metadata numbers and regular-file checks, keyboard focus alignment, kiosk restart and WM cleanup, ext2 mount options, update release directory permissions and maintenance lock, smaller image build staging and strict cleanup. These changes have not been runtime-tested.

## Phase 13 — software-only master test run

Run Python unit tests, Python compilation, Bash syntax and Lua syntax checks, simulated filesystem and metadata import tests, mocked CEC/IPC tests, UI tests under a virtual X display, performance profiling with synthetic libraries, and software review of image/update/recovery scripts. Image build validation may use a suitable virtual/build environment; no physical devices required. Do not mark tests passed without evidence.

## Separate hardware acceptance run (outside phase 13)

Physical Pi 4/5 boot and image flashing, TV visual comparison, HDMI-CEC interoperability, physical USB insertion/removal and filesystem mounting, real codec/hardware decode, standby/wake, thermal and long-duration measurements, and actual device recovery. Stable hardware certification remains separate from software development completion.
