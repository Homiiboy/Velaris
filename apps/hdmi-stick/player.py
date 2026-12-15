"""Native playback configuration, independent of Tk."""
import re
from pathlib import Path

def natural_key(value):
    return tuple((1,int(part)) if part.isdigit() else (0,part.casefold())
                 for part in re.split(r"(\d+)", str(value)))

def episode_queue(media, items, drive):
    # Only queue episodes from the same show and mounted drive.
    if media.category not in {"Serien","Anime","Cartoons","Animation"} or drive is None:
        return [media]
    try:
        relative = media.path.relative_to(drive.path)
    except ValueError:
        return [media]
    parts = relative.parts
    start = 1 if parts and parts[0] == "Velaris" else 0
    if len(parts) < start + 3:
        return [media]
    show = drive.path.joinpath(*parts[:start+2])
    return sorted({m.path:m for m in [*items,media] if m.category == media.category
                   and m.path.is_relative_to(show)}.values(),
                  key=lambda m:natural_key(m.path.relative_to(show)))

def command(media, items, drive, script=None, resume_dir=None, journal=None):
    script = script or Path(__file__).with_name("player.lua")
    queue = episode_queue(media, items, drive)
    index = queue.index(media)
    options = []
    if resume_dir is not None:
        options.append("--watch-later-directory="+str(resume_dir))
    if journal is not None:
        options.append("--script-opts=velaris_history="+str(journal))
    return ["mpv","--fullscreen","--no-terminal","--no-config","--osc=no",
            "--save-position-on-quit","--resume-playback=yes","--hwdec=auto-safe",
            "--load-scripts=no","--script="+str(script),"--autoload-files=no",
            "--playlist-start="+str(index),*options,"--",*[str(m.path) for m in queue]]
