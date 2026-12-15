"""Local profile state; writes are atomic and confined to the device."""
import hashlib
import json
import os
import time
import uuid
from pathlib import Path

AVATARS = ("red","blue","sealWhite","sealGray")
MAX_PROFILES = 5

from functools import lru_cache

@lru_cache(maxsize=32)
def volume_identity(drive, dev):
    try:
        for link in Path("/dev/disk/by-uuid").iterdir():
            try:
                if link.stat().st_rdev == dev:
                    return "uuid:"+link.name
            except OSError:
                continue
    except OSError:
        pass
    return str(drive.path)

def media_key(path, drive):
    # Stable across remounts if the volume UUID is available, otherwise use mount path.
    relative = path.relative_to(drive.path) if drive else path
    volume = str(drive.path) if drive else ""
    if drive:
        try:
            dev = drive.path.stat().st_dev
            volume = volume_identity(drive,dev)
        except OSError:
            pass
    return hashlib.sha256((volume+"\0"+str(relative)).encode()).hexdigest()

class Profiles:
    def __init__(self, root=None):
        self.root = Path(root) if root is not None else Path(os.environ.get("XDG_DATA_HOME",Path.home()/".local/share"))/"velaris-hdmi"/"profiles"
        self.root.mkdir(parents=True,exist_ok=True,mode=0o700)
        self.file = self.root/"profiles.json"
        if self.file.exists():
            self.data=json.loads(self.file.read_text(encoding="utf-8"))
        else:
            self.data={}
            self.create("Standard","red")

    def save(self):
        temp=self.root/"profiles.tmp"
        temp.write_text(json.dumps(self.data,ensure_ascii=False),encoding="utf-8")
        temp.chmod(0o600)
        temp.replace(self.file)

    def create(self,name,avatar):
        if len(self.data)>=MAX_PROFILES:
            raise ValueError("Maximal fünf Profile.")
        key=uuid.uuid4().hex
        self.data[key]={"name":self.validate(name,avatar),"avatar":avatar,"favorites":[],"history":{}}
        self.save()
        return key

    @staticmethod
    def validate(name,avatar):
        name=name.strip()
        if not name or len(name)>30 or avatar not in AVATARS:
            raise ValueError("Name: 1–30 Zeichen; gültigen Avatar wählen.")
        return name

    def edit(self,key,name,avatar):
        self.data[key].update(name=self.validate(name,avatar),avatar=avatar)
        self.save()

    def delete(self,key):
        if len(self.data)<=1:
            raise ValueError("Mindestens ein Profil muss bleiben.")
        del self.data[key]
        self.save()

    def toggle(self,key,media):
        favorites=self.data[key]["favorites"]
        if media in favorites: favorites.remove(media)
        else: favorites.append(media)
        self.save()

    def record(self,key,media,position,duration,seen=None):
        position=max(0,float(position))
        duration=max(0,float(duration))
        done=bool(seen) if seen is not None else duration>0 and position/duration>=0.95
        self.data[key]["history"][media]={"position":position,"duration":duration,"seen":done,"updated":time.time()}
        self.save()
