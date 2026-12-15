"""Offline media catalog. No GUI or third-party dependencies."""
import getpass
import os
from pathlib import Path
from dataclasses import dataclass
from metadata import Metadata, media_metadata, read_candidates, cached_metadata

CATEGORIES = {"Movies":"Filme","Series":"Serien","Anime":"Anime","Anime Movies":"Anime Filme","Cartoons":"Cartoons","Animation":"Animation"}
EXTENSIONS = {".mp4",".mkv",".webm",".mov",".avi",".m4v",".ts",".mpeg",".mpg"}

@dataclass(frozen=True)
class Media:
    path: Path
    category: str
    poster: Path | None
    backdrop: Path | None = None
    metadata: Metadata = Metadata()
    show: Path | None = None
    show_metadata: Metadata = Metadata()
    show_poster: Path | None = None
    episode_thumb: Path | None = None

def roots():
    configured = os.environ.get("VELARIS_MEDIA_ROOT")
    if configured:
        return [Path(configured).expanduser().absolute()]
    result = []
    user = getpass.getuser()
    for base in (Path("/media") / user, Path("/run/media") / user):
        try:
            result.extend(p for p in base.iterdir() if p.is_dir() and os.path.ismount(p))
        except OSError:
            continue
    return list(dict.fromkeys(result))

def contained(path, root):
    try:
        return path.resolve(strict=True).is_relative_to(root)
    except (OSError, RuntimeError):
        return False

def scan(drives=None, *, persistent=False, cache_path=None):
    if persistent:
        with cached_metadata(cache_path):
            return _scan(drives)
    return _scan(drives)

def _scan(drives=None):
    result = {}
    warnings = []
    for drive in roots() if drives is None else drives:
        try:
            drive = Path(drive).resolve(strict=True)
            if not drive.is_dir():
                raise NotADirectoryError(str(drive))
        except (OSError, RuntimeError) as error:
            warnings.append(str(error))
            continue
        for base in (drive / "Velaris", drive):
            for folder, category in CATEGORIES.items():
                root = base / folder
                if not root.is_dir() or not contained(root, drive):
                    continue
                boundary = root.resolve()
                shows = {}
                def onerror(error):
                    warnings.append(str(error))
                for directory, dirs, files in os.walk(root, followlinks=False, onerror=onerror):
                    dirs[:] = sorted(d for d in dirs if not (Path(directory) / d).is_symlink())
                    for filename in sorted(files):
                        path = Path(directory) / filename
                        if path.suffix.lower() not in EXTENSIONS or not path.is_file() or not contained(path, boundary):
                            continue
                        poster = None
                        for parent in (path.parent, *path.parent.parents):
                            if not parent.resolve().is_relative_to(boundary):
                                break
                            poster = next((p for p in (parent / (path.stem + "-poster.jpg"), parent / (path.stem + "-poster.png"), parent / (path.stem + ".jpg"), parent / "poster.jpg", parent / "poster.png", parent / "folder.jpg") if p.is_file() and contained(p, boundary)), None)
                            if poster or parent.resolve() == boundary:
                                break
                        backdrop = None
                        for parent in (path.parent, *path.parent.parents):
                            if not parent.resolve().is_relative_to(boundary):
                                break
                            backdrop = next((p for p in (parent / (path.stem + "-fanart.jpg"), parent / (path.stem + "-fanart.png"), parent / "backdrop.jpg", parent / "backdrop.png", parent / "fanart.jpg", parent / "fanart.png") if p.is_file() and contained(p, boundary)), None)
                            if backdrop or parent.resolve() == boundary:
                                break
                        relative = path.relative_to(root)
                        show = root / relative.parts[0] if category in {"Serien","Anime","Cartoons","Animation"} and len(relative.parts)>1 else None
                        meta = media_metadata(path,boundary,show is not None)
                        if show is not None and show not in shows:
                            shows[show] = (read_candidates([show/"tvshow.nfo",show/"metadata.json"],boundary),
                                           next((p for p in (show/"poster.jpg",show/"poster.png",show/"folder.jpg") if p.is_file() and contained(p,boundary)),None))
                        show_meta, show_poster = shows.get(show,(Metadata(),None))
                        thumb = next((p for p in (path.with_name(path.stem+"-thumb.jpg"), path.with_name(path.stem+"-thumb.png"), path.with_suffix(".jpg"), path.with_suffix(".png")) if p.is_file() and contained(p,boundary)),None)
                        result.setdefault(path.resolve(), Media(path, category, poster, backdrop,meta,show,show_meta,show_poster,thumb))
    return sorted(result.values(), key=lambda m: (m.category, str(m.path).casefold())), warnings
