# Velaris Portable (experimental)

Install the TV APK, connect a USB drive, and select **USB / Offline** from the server setup, login, profile selector or navigation. Select a media subfolder through Android's system folder picker. No Jellyfin login or network is required.

Example:
```
Velaris/
  Movies/
    Example (2020)/
      Example.mp4
      poster.jpg
  Series/
    Example/
      poster.jpg
      Season 01/
        S01E01.mkv
  Anime/
  Cartoons/
  Animation/
```

Select the Velaris directory, not the USB root if Android restricts root access. Categories come from the first directory level. Videos are grouped by their containing directory; poster.jpg, poster.png, folder.jpg, cover.jpg or matching filename artwork is optional. Playback positions are stored on the TV, not on the USB. Reopen or refresh the library after changing drives.

Limitations: firmware must expose USB storage through ACTION_OPEN_DOCUMENT_TREE; some Android TV devices omit that picker. Supported codecs depend on Media3 and device decoders. No automatic launch on insertion, metadata download, Jellyfin sync or Samsung/LG support.

Smoke test before release:
- Build the TV debug APK and install it on a Google TV device.
- Launch offline from fresh setup with Wi-Fi off.
- Select a USB subfolder containing MP4/MKV, nested seasons and posters.
- Navigate with D-pad, play, back out, reopen and check resume.
- Unplug while browsing/playing; refresh or select a different drive.
- Confirm existing Jellyfin login, profiles, playback and navigation still work.

## Phase 2: TV design

The offline home features a local hero, horizontal category rails, resume row, shared Velaris theme colors and D-pad focus restoration. Add optional backdrop.jpg, backdrop.png, fanart.jpg or fanart.png next to posters; artwork is inherited by nested folders. Without a backdrop the hero uses a poster or gradient. No network artwork is requested.

Additional smoke tests: check category scrolling, hero actions, poster loading, resume row and returning from playback on a real TV. Check large libraries and missing/corrupt artwork. Build and device verification are still pending.
