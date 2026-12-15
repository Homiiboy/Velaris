"""Local metadata only; never fetch URLs or write to media drives."""
from dataclasses import dataclass
from pathlib import Path
import json
import os
import sqlite3
from dataclasses import asdict
from contextlib import contextmanager
from contextvars import ContextVar
import re
import xml.etree.ElementTree as ET

@dataclass(frozen=True)
class Metadata:
    title: str = ""
    overview: str = ""
    year: str = ""
    genres: tuple = ()
    rating: str = ""
    certification: str = ""
    runtime: str = ""
    cast: tuple = ()
    season: int | None = None
    episode: int | None = None

def number(value):
    try:
        n = int(value)
        return n if n >= 0 else None
    except (ValueError, TypeError, OverflowError):
        return None

def string(value):
    return str(value).strip()[:8000] if isinstance(value,(str,int,float)) else ""

def names(value):
    if isinstance(value,str):
        value=[value]
    if not isinstance(value,list):
        return ()
    return tuple(s for item in value[:50] if (s:=string(item.get("Name",item.get("name","")) if isinstance(item,dict) else item)))

def parse(data, suffix):
    if suffix == ".json":
        obj=json.loads(data)
        if not isinstance(obj,dict):
            return Metadata()
        def get(*keys):
            return next((obj[k] for k in keys if k in obj and obj[k] is not None),"")
        runtime=get("runtime","Runtime")
        if not runtime and isinstance(get("RunTimeTicks"),(int,float)):
            runtime=round(get("RunTimeTicks")/600000000) if abs(get("RunTimeTicks")) < 10**18 else ""
        return Metadata(string(get("title","Name")),string(get("overview","Overview","plot")),
                        string(get("year","ProductionYear")) or string(get("PremiereDate","released"))[:4],names(get("genres","Genres")),
                        string(get("rating","CommunityRating")),string(get("certification","OfficialRating","mpaa")),
                        string(runtime),names(get("cast","People")),number(get("season","ParentIndexNumber")),
                        number(get("episode","IndexNumber")))
    if b"<!DOCTYPE" in data.upper() or b"<!ENTITY" in data.upper():
        return Metadata()
    root=ET.fromstring(data)
    def get(*keys):
        return next((string(root.findtext(k)) for k in keys if root.findtext(k)),"")
    return Metadata(get("title"),get("plot","outline"),get("year") or get("premiered","releasedate")[:4],tuple(string(x.text) for x in root.findall("genre") if x.text),
                    get("ratings/rating/value","rating"),get("mpaa","certification"),get("runtime"),
                    tuple(string(x.findtext("name")) for x in root.findall("actor") if x.findtext("name")),
                    number(get("season")),number(get("episode")))

_cache = ContextVar("metadata_cache", default=None)

@contextmanager
def cached_metadata(cache_path=None):
    """Persistent, disposable cache of parsed local sidecars, never video files."""
    db = None
    token = None
    try:
        try:
            path = Path(cache_path) if cache_path is not None else Path(os.environ.get("XDG_CACHE_HOME") or Path.home()/".cache")/"velaris-hdmi"/"metadata-v2.sqlite"
            path.parent.mkdir(parents=True, exist_ok=True)
            db = sqlite3.connect(path, timeout=1)
            db.execute("CREATE TABLE IF NOT EXISTS metadata (path TEXT PRIMARY KEY, stamp TEXT NOT NULL, payload TEXT NOT NULL, used INTEGER NOT NULL)")
        except (OSError, sqlite3.Error):
            if db is not None:
                db.close()
            db = None
        token = _cache.set(db)
        yield
    finally:
        if token is not None:
            _cache.reset(token)
        if db is not None:
            try:
                db.execute("DELETE FROM metadata WHERE used < CAST(strftime('%s','now') AS INTEGER)-7776000")
                db.commit()
            except sqlite3.Error:
                pass
            finally:
                db.close()

def cached_parse(path, file):
    stat = os.fstat(file.fileno())
    stamp = ":".join(str(v) for v in (stat.st_dev,stat.st_ino,stat.st_size,stat.st_mtime_ns,stat.st_ctime_ns))
    db = _cache.get()
    key = str(path)
    if db is not None:
        try:
            row = db.execute("SELECT payload FROM metadata WHERE path=? AND stamp=?", (key,stamp)).fetchone()
            if row:
                obj = json.loads(row[0])
                obj["genres"], obj["cast"] = tuple(obj["genres"]), tuple(obj["cast"])
                meta = Metadata(**obj)
                db.execute("UPDATE metadata SET used=CAST(strftime('%s','now') AS INTEGER) WHERE path=?", (key,))
                return meta
        except (sqlite3.Error, ValueError, TypeError, KeyError):
            pass
    data = file.read(1024*1024+1)
    if len(data)>1024*1024:
        return None
    meta = parse(data,path.suffix.lower())
    if db is not None:
        try:
            db.execute("INSERT OR REPLACE INTO metadata VALUES (?,?,?,CAST(strftime('%s','now') AS INTEGER))", (key,stamp,json.dumps(asdict(meta))))
        except sqlite3.Error:
            pass
    return meta

def read_candidates(paths, boundary):
    for path in paths:
        try:
            if not path.is_file() or not path.resolve(strict=True).is_relative_to(boundary):
                continue
            with path.open("rb") as file:
                meta = cached_parse(path,file)
            if meta is not None:
                return meta
        except (OSError,ValueError,RuntimeError,ET.ParseError,TypeError):
            continue
    return Metadata()

def media_metadata(path,boundary,is_series=False):
    candidates=[path.with_suffix(".nfo"),path.with_suffix(".json")]
    if not is_series:
        candidates += [path.parent/"movie.nfo",path.parent/"metadata.json"]
    meta=read_candidates(candidates,boundary)
    match=re.search(r"(?i)S(\d+)[ ._-]*E(\d+)|(?<!\d)(\d{1,2})x(\d{1,3})(?!\d)",path.stem)
    if match:
        from dataclasses import replace
        meta=replace(meta,season=meta.season if meta.season is not None else int(match[1] or match[3]),
                     episode=meta.episode if meta.episode is not None else int(match[2] or match[4]))
    return meta

def clean_title(value):
    """Conservative filename fallback; do not modify explicit metadata."""
    value = re.split(r"(?i)(?:[ ._]+)(?:1080p|720p|2160p|480p|4k|bluray|blu-ray|web[- .]?dl|webrip|hdtv|x264|x265|hevc)(?=$|[ ._-])", value, maxsplit=1)[0]
    value = re.sub(r"[._]+", " ", value)
    return re.sub(r"\s+", " ", value).strip(" -")

def title_for(media):
    if media.show:
        return media.show_metadata.title or clean_title(media.show.name) or media.show.name
    return media.metadata.title or clean_title(media.path.stem) or media.path.stem

def matches(media, query="", genre="", year=""):
    meta = media.show_metadata if media.show else media.metadata
    haystack = " ".join((title_for(media), media.metadata.title, media.path.stem, *meta.cast, *meta.genres)).casefold()
    return (all(term in haystack for term in query.casefold().split())
            and (not genre or any(genre.casefold() == g.casefold() for g in meta.genres))
            and (not year or meta.year == year))
