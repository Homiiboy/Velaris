"""Read-only mount monitoring; the desktop handles mounting and authorization."""
from dataclasses import dataclass
from pathlib import Path
import re
from library import roots

@dataclass(frozen=True)
class Drive:
    path: Path
    identity: str

def unescape(value):
    return re.sub(r"\\([0-7]{3})", lambda m: chr(int(m.group(1), 8)), value)

def mount_ids(text):
    result = {}
    for line in text.splitlines():
        fields = line.split()
        if len(fields) >= 6:
            result[Path(unescape(fields[4]))] = fields[0] + ":" + fields[2]
    return result

def snapshot(paths=None, mounts=None):
    if mounts is None:
        try:
            mounts = mount_ids(Path("/proc/self/mountinfo").read_text())
        except OSError:
            mounts = {}
    result = []
    for path in roots() if paths is None else paths:
        try:
            path = Path(path).resolve(strict=True)
            if path.is_dir():
                stat = path.stat()
                result.append(Drive(path, mounts.get(path, f"{stat.st_dev}:{stat.st_ino}")))
        except (OSError, RuntimeError):
            continue
    return tuple(sorted(set(result), key=lambda d: (str(d.path), d.identity)))

def owner(path, drives):
    matches = [d for d in drives if path.is_relative_to(d.path)]
    return max(matches, key=lambda d: len(d.path.parts), default=None)
