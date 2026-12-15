"""Local metadata only; never fetch URLs or write to media drives."""
from dataclasses import dataclass
from pathlib import Path
import json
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
    except (ValueError, TypeError):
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
            runtime=round(get("RunTimeTicks")/600000000)
        return Metadata(string(get("title","Name")),string(get("overview","Overview","plot")),
                        string(get("year","ProductionYear")),names(get("genres","Genres")),
                        string(get("rating","CommunityRating")),string(get("certification","OfficialRating","mpaa")),
                        string(runtime),names(get("cast","People")),number(get("season","ParentIndexNumber")),
                        number(get("episode","IndexNumber")))
    if b"<!DOCTYPE" in data.upper() or b"<!ENTITY" in data.upper():
        return Metadata()
    root=ET.fromstring(data)
    def get(*keys):
        return next((string(root.findtext(k)) for k in keys if root.findtext(k)),"")
    return Metadata(get("title"),get("plot","outline"),get("year"),tuple(string(x.text) for x in root.findall("genre") if x.text),
                    get("rating","ratings/rating/value"),get("mpaa","certification"),get("runtime"),
                    tuple(string(x.findtext("name")) for x in root.findall("actor") if x.findtext("name")),
                    number(get("season")),number(get("episode")))

def read_candidates(paths, boundary):
    for path in paths:
        try:
            if not path.resolve(strict=True).is_relative_to(boundary):
                continue
            with path.open("rb") as file:
                data=file.read(1024*1024+1)
            if len(data)>1024*1024:
                continue
            return parse(data,path.suffix.lower())
        except (OSError,ValueError,RuntimeError,ET.ParseError,TypeError):
            continue
    return Metadata()

def media_metadata(path,boundary,is_series=False):
    candidates=[path.with_suffix(".nfo"),path.with_suffix(".json")]
    if not is_series:
        candidates += [path.parent/"movie.nfo",path.parent/"metadata.json"]
    meta=read_candidates(candidates,boundary)
    match=re.search(r"(?i)S(\d+)E(\d+)",path.stem)
    if match:
        from dataclasses import replace
        meta=replace(meta,season=meta.season if meta.season is not None else int(match[1]),
                     episode=meta.episode if meta.episode is not None else int(match[2]))
    return meta
