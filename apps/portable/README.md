# Velaris Portable

Standalone offline browser edition, separate from the installed Android TV offline mode.

1. Copy the contents of apps/portable to a USB drive.
2. Create Movies, Series, Anime, Anime Movies, Cartoons or Animation folders and copy your own media. Optional poster.jpg and backdrop.jpg can live beside the videos.
3. On a PC with Python 3.9+ run `python build_library.py` from the USB folder after changing media.
4. Open index.html directly from the USB drive in a browser. No server, internet, Jellyfin or Velaris installation required.

The generated library.js uses relative URLs, so moving the drive does not require regenerating it. Browser playback depends on supported codecs (MP4 H.264/AAC is a good starting point); MKV and other containers may not play. No automatic launch on insertion. Most TV firmware cannot open arbitrary local HTML or programs from USB; this edition is not a universal smart TV app. Native portable executables and HDMI hardware are future options. No compiled executable or TV compatibility test has been completed.
