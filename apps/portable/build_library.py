#!/usr/bin/env python3
"""Run on the USB drive after copying media. No third-party dependencies."""
import json
from pathlib import Path
from urllib.parse import quote

ROOT = Path(__file__).resolve().parent
CATEGORIES = {"Movies":"Filme","Series":"Serien","Anime":"Anime","Anime Movies":"Anime Filme","Cartoons":"Cartoons","Animation":"Animation"}
VIDEO = {".mp4",".mkv",".webm",".mov",".m4v",".avi",".ts"}
def url(path):
    return quote(path.relative_to(ROOT).as_posix(), safe="/")
def art(path, names):
    for directory in [path.parent, *path.parent.parents]:
        if directory == ROOT or ROOT not in directory.parents:
            break
        for name in names:
            candidate = directory / name
            if candidate.is_file() and candidate.resolve().is_relative_to(ROOT):
                return url(candidate)
    return None

items = []
for folder, category in CATEGORIES.items():
    for path in sorted((ROOT / folder).rglob("*")):
        if not path.is_file() or path.suffix.lower() not in VIDEO or not path.resolve().is_relative_to(ROOT):
            continue
        relative = path.relative_to(ROOT / folder)
        items.append({"title":path.stem,"category":category,"group":relative.parts[0] if len(relative.parts)>1 else "",
                      "video":url(path),"poster":art(path,[path.stem+".jpg","poster.jpg","poster.png","folder.jpg"]),
                      "backdrop":art(path,["backdrop.jpg","backdrop.png","fanart.jpg"])})
target = ROOT / "library.js"
temp = ROOT / "library.js.tmp"
temp.write_text("window.VELARIS_LIBRARY = "+json.dumps(items,ensure_ascii=True)+";\n",encoding="utf-8")
temp.replace(target)
print(f"{len(items)} videos indexed. Open index.html.")
