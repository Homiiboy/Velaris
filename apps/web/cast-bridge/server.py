"""Velaris local Chromecast bridge. Runs on ZimaOS host network for mDNS discovery.

All commands require a valid Jellyfin token; commands operate only on devices
discovered by the bridge. Do not expose this service to the public internet.
"""
import atexit
import json
import logging
import os
import threading
import time
import math
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urljoin, urlsplit, urlunsplit, parse_qsl
from urllib.request import Request, urlopen

import pychromecast

logging.basicConfig(level=logging.INFO, format="%(levelname)s %(message)s")
LOG = logging.getLogger("velaris.cast")
BIND = os.getenv("CAST_BRIDGE_BIND", "0.0.0.0")
PORT = int(os.getenv("CAST_BRIDGE_PORT", "8766"))
JELLYFIN_LOCAL = os.getenv("JELLYFIN_LOCAL_URL", "http://127.0.0.1:8097").rstrip("/")
JELLYFIN_CAST = os.getenv("JELLYFIN_CAST_URL", "http://192.168.254.74:8097").rstrip("/")
KNOWN_HOSTS = [host.strip() for host in os.getenv("CAST_KNOWN_HOSTS", "").split(",") if host.strip()]
_LOCK = threading.RLock()
_DEVICES = {}
_DEVICE_LOCKS = {}
_DISCOVERY_LOCK = threading.Lock()
_DISCOVERY_BROWSER = None  # Keep Zeroconf alive while Chromecast sockets need mDNS.
_DISCOVERY_READY = threading.Event()
_ACTIVE = {}  # Device uuid -> Jellyfin user ID. Never persist credentials.
_MAX_BODY = 4096
_RECEIVER_ID = os.getenv("VELARIS_CAST_APP_ID", "").strip().upper()
if _RECEIVER_ID and (len(_RECEIVER_ID) != 8 or any(c not in "0123456789ABCDEF" for c in _RECEIVER_ID)):
    raise ValueError("VELARIS_CAST_APP_ID must be an eight-digit Cast application ID")
_OWNER_LOCKS = {}
_SESSION_APP = {}
_PERSISTENT = set()  # Explicitly connected device IDs; stop media is not disconnect.
_MEDIA_ITEMS = {}
_THEMES = {'purple','green','yellow','red','orange','blue'}
_DEFAULT_RECEIVER = "CC1AD845"



def jellyfin_get(path, token):
    req = Request(JELLYFIN_LOCAL + path, headers={"X-Emby-Token": token, "Accept": "application/json"})
    with urlopen(req, timeout=8) as response:
        return json.load(response)



# Chromecast receivers cannot use the PWA's authenticated Jellyfin session.
# Negotiate a receiver-compatible source using the same Jellyfin PlaybackInfo
# endpoint the working local player uses, then rewrite it to the LAN origin.
_CAST_PROFILE = {
    "Name": "Velaris Chromecast (H.264/AAC)",
    "MaxStreamingBitrate": 12_000_000,
    "MaxStaticBitrate": 12_000_000,
    "DirectPlayProfiles": [
        {"Type": "Video", "Container": "mp4,m4v,mov",
         "VideoCodec": "h264", "AudioCodec": "aac,mp3"}
    ],
    "TranscodingProfiles": [
        {"Type": "Video", "Context": "Streaming", "Protocol": "hls",
         "Container": "ts", "VideoCodec": "h264", "AudioCodec": "aac",
         "Conditions": []}
    ],
    "SubtitleProfiles": [],
    "CodecProfiles": [],
    "ContainerProfiles": [],
}


def cast_auth(token, device_id):
    return {"X-Emby-Token": token, "X-Emby-Authorization":
            'MediaBrowser Client="Velaris Cast", Device="Chromecast", DeviceId="velaris-cast-' +
            uuid.uuid5(uuid.NAMESPACE_URL, str(device_id)).hex + '", Version="4.5.0"'}


def jellyfin_playback_info(item_id, user_id, token, audio=None, subtitle=None, device_id="bridge"):
    body = json.dumps({
        "UserId": user_id,
        "IsPlayback": True,
        "AutoOpenLiveStream": True,
        "EnableDirectPlay": True,
        "EnableDirectStream": True,
        "EnableTranscoding": True,
        "MaxStreamingBitrate": 12_000_000,
        "DeviceProfile": _CAST_PROFILE,
        **({"AudioStreamIndex": audio} if audio is not None else {}),
        **({"SubtitleStreamIndex": subtitle} if subtitle is not None else {}),
    }).encode("utf-8")
    req = Request(
        JELLYFIN_LOCAL + "/Items/" + quote(item_id) + "/PlaybackInfo",
        data=body,
        headers={
            **cast_auth(token, device_id), "Accept": "application/json",
            "Content-Type": "application/json",
        },
        method="POST",
    )
    with urlopen(req, timeout=12) as response:
        return json.load(response)


def cast_media_source(item_id, token, playback, audio=None, subtitle=None):
    """Return LAN URL and receiver MIME; never return an unplayable source path."""
    sources = playback.get("MediaSources") or []
    if not sources:
        raise RuntimeError("Jellyfin hat keine abspielbare Medienquelle zurückgegeben.")
    source = sources[0]
    source_id = source.get("Id") or ""
    session_id = playback.get("PlaySessionId") or ""
    container = str(source.get("Container") or "").lower()
    codecs = {str(track.get("Type") or "").lower():
              str(track.get("Codec") or "").lower()
              for track in (source.get("MediaStreams") or [])
              if track.get("Type") in ("Video", "Audio")}
    can_direct = (
        source.get("SupportsDirectPlay") is not False
        and container in ("mp4", "m4v", "mov")
        and codecs.get("video") == "h264"
        and codecs.get("audio") in ("aac", "mp3")
    )
    if can_direct and audio is None and subtitle is None:
        params = {"Static": "true", "api_key": token}
        if source_id:
            params["MediaSourceId"] = source_id
        if session_id:
            params["PlaySessionId"] = session_id
        url = JELLYFIN_CAST + "/Videos/" + quote(item_id) + "/stream.mp4?" + urlencode(params)
        return url, "video/mp4", "Direct Play"

    transcoding = source.get("TranscodingUrl") or ""
    if transcoding and audio is None and subtitle is None:
        # A negotiated path is trusted only if it belongs to our Jellyfin
        # server. Never send credentials to an external playback endpoint.
        parts = urlsplit(urljoin(JELLYFIN_LOCAL + "/", transcoding))
        allowed = {urlsplit(JELLYFIN_LOCAL).netloc, urlsplit(JELLYFIN_CAST).netloc}
        if parts.netloc not in allowed or parts.scheme not in ("http", "https"):
            raise RuntimeError("Jellyfin lieferte eine unerwartete Streaming-Adresse.")
        params = dict(parse_qsl(parts.query, keep_blank_values=True))
        if not any(k.lower() == "api_key" or k.lower() == "apikey" for k in params):
            params["api_key"] = token
        path = parts.path
        url = JELLYFIN_CAST + path + "?" + urlencode(params)
        if path.lower().endswith(".m3u8"):
            return url, "application/vnd.apple.mpegurl", "HLS Transcoding"
        if path.lower().endswith(".mp4"):
            return url, "video/mp4", "MP4 Transcoding"
        raise RuntimeError("Jellyfin lieferte ein unbekanntes Streamingformat.")

    if source.get("SupportsTranscoding") is False:
        raise RuntimeError(
            "Der Film ist auf Chromecast nicht direkt abspielbar und "
            "Jellyfin erlaubt für diese Medienquelle kein Transcoding."
        )
    params = {
        "api_key": token, "VideoCodec": "h264", "AudioCodec": "aac",
        "TranscodingContainer": "ts", "MaxStreamingBitrate": "12000000",
    }
    if audio is not None:
        params["AudioStreamIndex"] = audio
    if subtitle is not None:
        params["SubtitleStreamIndex"] = subtitle
        if subtitle >= 0:
            params["SubtitleMethod"] = "Encode"
    if source_id:
        params["MediaSourceId"] = source_id
    if session_id:
        params["PlaySessionId"] = session_id
    url = JELLYFIN_CAST + "/Videos/" + quote(item_id) + "/master.m3u8?" + urlencode(params)
    return url, "application/vnd.apple.mpegurl", "HLS Transcoding (fallback)"

def check_cast_jellyfin_url():
    """The Chromecast must reach this LAN endpoint independently of the iPhone/Tailscale."""
    url = JELLYFIN_CAST + "/System/Info/Public"
    try:
        with urlopen(Request(url, headers={"Accept": "application/json"}), timeout=5) as response:
            if response.status != 200:
                raise RuntimeError("Der Jellyfin-Server antwortet unter der Chromecast-Adresse nicht korrekt.")
            data = json.load(response)
            if not isinstance(data, dict) or not (data.get("ServerName") or data.get("Version")):
                raise RuntimeError("Die Chromecast-Adresse liefert keine gültigen Jellyfin-Serverdaten.")
    except (HTTPError, URLError, OSError, ValueError) as exc:
        LOG.warning("Cast Jellyfin LAN endpoint unavailable: %s", type(exc).__name__)
        raise RuntimeError(
            "Jellyfin ist über die für Chromecast eingestellte LAN-Adresse nicht erreichbar ("
            + JELLYFIN_CAST + "). Bitte JELLYFIN_CAST_URL in apps/web/.env prüfen."
        ) from exc


def _remember_cast(cast):
    """Receive devices asynchronously while keeping the live browser available."""
    if cast.uuid is None:
        return
    with _LOCK:
        _DEVICES.setdefault(str(cast.uuid), cast)
    _DISCOVERY_READY.set()


def _device_list():
    with _LOCK:
        return [
            dict(id=k, name=cast.name, model=cast.cast_info.model_name or "")
            for k, cast in _DEVICES.items()
        ]


def discover(force=False):
    """Start mDNS once and keep the browser alive for subsequent /play calls.

    Stopping a CastBrowser immediately after listing devices shuts down its
    Zeroconf event loop, which is still required by Chromecast.socket_client.
    For additional devices, the long-lived browser delivers new callbacks.
    """
    global _DISCOVERY_BROWSER
    if _DISCOVERY_BROWSER is None:
        with _DISCOVERY_LOCK:
            if _DISCOVERY_BROWSER is None:
                _DISCOVERY_READY.clear()
                # Non-blocking discovery callback updates the shared device map
                # after the initial request as well.
                _DISCOVERY_BROWSER = pychromecast.get_chromecasts(
                    blocking=False, callback=_remember_cast,
                    tries=1, timeout=8, known_hosts=KNOWN_HOSTS or None
                )
                LOG.info("Chromecast discovery started; mDNS kept alive for playback")
    if not _DISCOVERY_READY.is_set():
        _DISCOVERY_READY.wait(timeout=4)
    return _device_list()


def stop_discovery():
    """Close sockets before shutting down the shared Zeroconf event loop."""
    global _DISCOVERY_BROWSER
    with _DISCOVERY_LOCK:
        browser = _DISCOVERY_BROWSER
        _DISCOVERY_BROWSER = None
        with _LOCK:
            casts = list(_DEVICES.values())
            _DEVICES.clear()
            _ACTIVE.clear()
            _PERSISTENT.clear()
            _SESSION_APP.clear()
            _MEDIA_ITEMS.clear()
        for cast in casts:
            try:
                if cast.socket_client.is_alive():
                    cast.disconnect(timeout=2)
            except Exception:
                LOG.debug("Cast socket cleanup failed", exc_info=True)
        if browser is not None:
            browser.stop_discovery()


atexit.register(stop_discovery)


def device_for(device_id, user_id, allow_new=False):
    with _LOCK:
        cast = _DEVICES.get(device_id)
        owner = _ACTIVE.get(device_id)
    if cast is None:
        raise ValueError("Chromecast nicht gefunden. Bitte Geräte erneut suchen.")
    if owner is not None and not session_alive(device_id, cast):
        forget_session(device_id)
        owner = None
    if owner is not None and owner != user_id:
        raise PermissionError("Dieses Gerät wird von einem anderen Profil verwendet.")
    if owner is None and not allow_new:
        raise ValueError("Für dieses Profil läuft keine Cast-Sitzung.")
    return cast


def device_lock(device_id):
    with _LOCK:
        return _DEVICE_LOCKS.setdefault(device_id, threading.RLock())


def owner_lock(user_id):
    with _LOCK:
        return _OWNER_LOCKS.setdefault(user_id, threading.RLock())


def connected_cast(device_id, user_id):
    """Call only under the device lock; Python threads cannot be restarted."""
    cast = device_for(device_id, user_id, allow_new=True)
    for attempt in range(2):
        client = cast.socket_client
        if client.ident is not None and not client.is_alive():
            with _LOCK:
                _ACTIVE.pop(device_id, None)
                _PERSISTENT.discard(device_id)
                _SESSION_APP.pop(device_id, None)
                _MEDIA_ITEMS.pop(device_id, None)
                cast = pychromecast.get_chromecast_from_cast_info(
                    cast.cast_info, _DISCOVERY_BROWSER.zc, tries=1, timeout=8
                )
                _DEVICES[device_id] = cast
            LOG.info("Recreated stopped Chromecast connection for %s", device_id)
        try:
            cast.wait(timeout=12)
            if not cast.socket_client.is_alive():
                raise RuntimeError("Chromecast connection ended")
            return cast
        except RuntimeError as exc:
            if attempt or "threads can only be started once" not in str(exc).lower():
                raise
            # A socket may terminate between is_alive() and wait().
            with _LOCK:
                _ACTIVE.pop(device_id, None)
                _PERSISTENT.discard(device_id)
                _SESSION_APP.pop(device_id, None)
                cast = pychromecast.get_chromecast_from_cast_info(
                    cast.cast_info, _DISCOVERY_BROWSER.zc, tries=1, timeout=8
                )
                _DEVICES[device_id] = cast
            LOG.info("Recreated Chromecast after thread restart race for %s", device_id)
    raise RuntimeError("Chromecast konnte nicht verbunden werden.")


def receiver_app(cast):
    status = cast.status
    return getattr(status, "app_id", None)


class ReceiverLaunchError(RuntimeError):
    pass


def launch_receiver(cast, device_id=None):
    """Reuse a live owned receiver; otherwise try custom, then standard."""
    if device_id is not None and session_alive(device_id, cast):
        return _SESSION_APP[device_id]
    preferred = _RECEIVER_ID or _DEFAULT_RECEIVER
    targets = [preferred] if preferred == _DEFAULT_RECEIVER else [preferred, _DEFAULT_RECEIVER]
    for target in targets:
        try:
            if receiver_app(cast) != target:
                cast.start_app(target, timeout=12)
            deadline = time.monotonic() + 12
            while receiver_app(cast) != target:
                if time.monotonic() >= deadline:
                    raise TimeoutError("Receiver launch timed out")
                time.sleep(0.1)
            if target != preferred:
                LOG.info("Cast fallback receiver active: %s", target)
            return target
        except Exception as exc:
            # Do not log raw exceptions: they may contain authenticated stream URLs.
            LOG.warning("Cast receiver launch failed: app=%s error=%s", target, type(exc).__name__)
            if target != targets[-1]:
                LOG.info("Trying standard Google Cast receiver %s", _DEFAULT_RECEIVER)
    raise ReceiverLaunchError("Weder der Velaris Receiver noch der Google Standard-Receiver konnte gestartet werden." if len(targets) > 1 else "Google Standard-Receiver konnte nicht gestartet werden.")


def session_alive(device_id, cast):
    if not cast.socket_client.is_alive():
        return False
    expected = _SESSION_APP.get(device_id)
    return bool(expected and receiver_app(cast) == expected)


# Playback reporting is owned by the bridge, not the browser lifecycle.
def report_cast(entry, event, position, paused=False):
    body = {k: v for k, v in entry["report"].items() if v is not None}
    body.update(PositionTicks=max(0, int(position * 10000000)), IsPaused=paused)
    req = Request(JELLYFIN_LOCAL + "/Sessions/Playing" + event,
                  data=json.dumps(body).encode("utf-8"), method="POST",
                  headers={**cast_auth(entry["token"], entry.get("device_id", "bridge")),
                           "Content-Type": "application/json"})
    try:
        with urlopen(req, timeout=5) as response:
            LOG.info("Cast Jellyfin report event=%s position=%.1fs paused=%s HTTP=%s",
                     event or "Start", position, paused, response.status)
        return True
    except HTTPError as exc:
        LOG.warning("Cast Jellyfin report rejected event=%s HTTP=%s", event or "Start", exc.code)
    except (URLError, OSError, ValueError) as exc:
        LOG.warning("Cast Jellyfin report failed event=%s error=%s", event or "Start", type(exc).__name__)
    return False


def matches_cast_media(entry, status):
    if status is None:
        return False
    # Prefer the unique LOAD marker; tolerate URL query reordering or dropped
    # credentials only on the same origin and path, without conflicting IDs.
    custom = getattr(status, "media_custom_data", None)
    if isinstance(custom, dict) and custom.get("velarisLoadId"):
        return custom["velarisLoadId"] == entry.get("load_id")
    actual = getattr(status, "content_id", None)
    if not actual or not entry.get("url"):
        return False
    if actual == entry["url"]:
        return True
    try:
        expected, received = urlsplit(entry["url"]), urlsplit(actual)
        if not expected.netloc or (expected.scheme, expected.netloc, expected.path) != (received.scheme, received.netloc, received.path):
            return False
        left = {k.lower(): v for k, v in parse_qsl(expected.query)}
        right = {k.lower(): v for k, v in parse_qsl(received.query)}
        return all(left[k] == right[k] for k in ("mediasourceid", "playsessionid") if k in left and k in right)
    except ValueError:
        return False


def refresh_cast_status(cast):
    if cast is None:
        return
    try:
        cast.media_controller.update_status()
    except Exception as exc:
        LOG.debug("Cast status request failed: %s", type(exc).__name__)


def sync_cast_progress(device_id, cast, final=False):
    entry = _MEDIA_ITEMS.get(device_id)
    if not entry or "report" not in entry:
        return
    status = cast.media_controller.status if cast is not None else None
    state = getattr(status, "player_state", None)
    matched = matches_cast_media(entry, status)
    media_session = getattr(status, "media_session_id", None)
    if matched and state in ("PLAYING", "PAUSED", "BUFFERING"):
        if media_session is not None:
            entry["media_session"] = media_session
        position = getattr(status, "adjusted_current_time", None)
        if position is None:
            position = getattr(status, "current_time", None)
        if isinstance(position, (int, float)) and math.isfinite(position):
            entry["position"] = max(0, position)
        entry["observed"] = True
        if not entry["started"]:
            entry["started"] = report_cast(entry, "", entry["position"], state == "PAUSED")
        if entry["started"] and not final:
            report_cast(entry, "/Progress", entry["position"], state == "PAUSED")
    elif not final and not (entry.get("observed") and state == "IDLE"):
        if time.monotonic() - entry.get("last_diagnostic", 0) >= 30:
            entry["last_diagnostic"] = time.monotonic()
            LOG.info("Cast progress waiting state=%s media_match=%s content_present=%s",
                     state, matched, bool(getattr(status, "content_id", None)))
        return
    if final or (entry.get("observed") and state == "IDLE"):
        same_session = matched or (media_session is not None and media_session == entry.get("media_session"))
        if same_session and state == "IDLE" and getattr(status, "idle_reason", None) == "FINISHED":
            entry["position"] = entry["duration"] or entry["position"]
        if entry.get("observed"):
            if not entry["started"]:
                entry["started"] = report_cast(entry, "", entry["position"])
            report_cast(entry, "/Stopped", entry["position"])
        _MEDIA_ITEMS.pop(device_id, None)


def progress_worker():
    LOG.info("Cast progress worker started")
    while True:
        time.sleep(5)
        with _LOCK:
            ids = list(_MEDIA_ITEMS)
        for key in ids:
            try:
                with device_lock(key):
                    cast = _DEVICES.get(key)
                    alive = cast is not None and session_alive(key, cast)
                    if alive:
                        refresh_cast_status(cast)
                    if alive:
                        smart_cast_tick(key, cast)
                    sync_cast_progress(key, cast, final=not alive)
            except Exception as exc:
                LOG.warning("Cast progress synchronization failed: %s", type(exc).__name__)


def forget_session(device_id):
    sync_cast_progress(device_id, _DEVICES.get(device_id), final=True)
    with _LOCK:
        _ACTIVE.pop(device_id, None)
        _PERSISTENT.discard(device_id)
        _SESSION_APP.pop(device_id, None)
        _MEDIA_ITEMS.pop(device_id, None)


def release_other_sessions(user_id, keep):
    """Call under the owner lock, never while holding another device lock."""
    with _LOCK:
        ids = [key for key, owner in _ACTIVE.items() if owner == user_id and key != keep]
    for key in ids:
        with device_lock(key):
            with _LOCK:
                if _ACTIVE.get(key) != user_id:
                    continue
                cast = _DEVICES.get(key)
            if cast is not None and session_alive(key, cast):
                sync_cast_progress(key, cast, final=True)
                cast.quit_app()
            forget_session(key)


def playback_prefs(value):
    value = value if isinstance(value, dict) else {}
    return {key: value.get(key) is True for key in ("autoNext", "skipIntro", "skipCredits")}


def load_segments(item_id, token):
    try:
        data = jellyfin_get("/MediaSegments/" + quote(item_id), token)
        rows = data if isinstance(data, list) else data.get("Items", [])
        result = []
        for row in rows:
            kind = str(row.get("Type", "")).lower()
            start, end = row.get("StartTicks"), row.get("EndTicks")
            if kind in ("intro", "outro", "credits") and type(start) is int and type(end) is int and 0 <= start < end:
                result.append({"type": "intro" if kind == "intro" else "credits", "start": start / 10000000, "end": end / 10000000})
        return sorted(result, key=lambda x: x["start"])
    except (HTTPError, URLError, OSError, ValueError, TypeError, AttributeError):
        return []


def load_episodes(item, user_id, token):
    if item.get("Type") != "Episode" or not item.get("SeriesId"):
        return []
    try:
        rows = []
        for offset in range(0, 10000, 200):
            query = urlencode({"UserId": user_id, "StartIndex": offset, "Limit": 200, "EnableImages": "false"})
            page = jellyfin_get("/Shows/" + quote(item["SeriesId"]) + "/Episodes?" + query, token).get("Items", [])
            rows.extend(page)
            if len(page) < 200:
                break
        return [{"id": x["Id"], "name": x.get("Name") or "Episode", "season": x.get("ParentIndexNumber") or 0,
                 "episode": x.get("IndexNumber") or 0} for x in sorted(
                     (x for x in rows if x.get("Type") == "Episode" and x.get("Id") and not x.get("IsMissing")),
                     key=lambda x: (x.get("ParentIndexNumber") or 0, x.get("IndexNumber") or 0))]
    except (HTTPError, URLError, OSError, ValueError, TypeError, AttributeError):
        return []


def next_episode(entry):
    episodes = entry.get("episodes", [])
    for i, episode in enumerate(episodes):
        if episode["id"] == entry.get("itemId"):
            return episodes[i + 1] if i + 1 < len(episodes) else None
    return None


def active_segment(entry, position):
    return next((x for x in entry.get("segments", []) if x["start"] <= position < x["end"] - 0.5), None)


def skip_segment(cast, entry, kind=None):
    status = cast.media_controller.status
    if not entry or not matches_cast_media(entry, status) or getattr(status, "player_state", None) not in ("PLAYING", "PAUSED"):
        return False
    position = getattr(status, "adjusted_current_time", None)
    if position is None:
        position = getattr(status, "current_time", 0) or 0
    segment = active_segment(entry, position)
    if not segment or (kind and segment["type"] != kind):
        return False
    key = (segment["type"], segment["start"])
    if key in entry.setdefault("skipped", set()):
        return False
    end = min(segment["end"], entry.get("duration") or segment["end"])
    if end <= position:
        return False
    cast.media_controller.seek(end)
    entry["skipped"].add(key)
    LOG.info("Cast skipped %s to %.1fs", segment["type"], end)
    return True


def start_cast_media(device_id, user_id, token, item_id, audio=None, subtitle=None, theme="purple",
                     prefs=None, changing=False, from_start=False):
    prefs = playback_prefs(prefs)
    item = jellyfin_get("/Users/" + quote(user_id) + "/Items/" + quote(item_id), token)
    if item.get("Type") not in ("Movie", "Episode"):
        raise ValueError("Nur Filme und Episoden können abgespielt werden.")
    check_cast_jellyfin_url()
    cast = connected_cast(device_id, user_id)
    # Select a playable receiver source before sending LOAD. The TV
    # fetches it over LAN; the PWA's Tailscale URL is not usable there.
    playback = jellyfin_playback_info(item_id, user_id, token, audio, subtitle, device_id)
    streams = (playback.get("MediaSources") or [{}])[0].get("MediaStreams") or []
    tracks = [{"index": t.get("Index"), "type": t.get("Type"), "name": t.get("DisplayTitle") or t.get("Language") or str(t.get("Index"))}
              for t in streams if t.get("Type") in ("Audio", "Subtitle") and isinstance(t.get("Index"), int)]
    if audio is not None and not any(t["index"] == audio and t["type"] == "Audio" for t in tracks):
        raise ValueError("Audiospur nicht verfügbar.")
    if subtitle is not None and subtitle != -1 and not any(t["index"] == subtitle and t["type"] == "Subtitle" for t in tracks):
        raise ValueError("Untertitel nicht verfügbar.")
    url, mime, mode = cast_media_source(item_id, token, playback, audio, subtitle)
    position = max(0, getattr(cast.media_controller.status, "current_time", 0) or 0) if changing else (0 if from_start else max(0, (item.get("UserData", {}).get("PlaybackPositionTicks") or 0) / 10000000))
    LOG.info("Cast media request device=%s mode=%s mime=%s", cast.name, mode, mime)
    segments = load_segments(item_id, token)
    episodes = load_episodes(item, user_id, token)
    target = launch_receiver(cast, device_id)
    sync_cast_progress(device_id, cast, final=True)
    title = item.get("SeriesName") or item.get("Name", "Velaris")
    subtitle_text = ("S%s E%s · %s" % (item.get("ParentIndexNumber", ""), item.get("IndexNumber", ""), item.get("Name", ""))) if item.get("SeriesName") else ""
    artwork = JELLYFIN_CAST + "/Items/" + quote(item_id) + "/Images/Primary?maxWidth=640"
    load_id = uuid.uuid4().hex
    cast.media_controller.play_media(url, mime, title=title, thumb=artwork,
                                     media_info={"customData": {"theme": theme, "velarisLoadId": load_id}, "metadata": {"metadataType": 0, "title": title, "subtitle": subtitle_text, "images": [{"url": artwork}]}},
                                     current_time=position,
                                     autoplay=not (changing and getattr(cast.media_controller.status, "player_state", None) == "PAUSED"),
                                     stream_type="BUFFERED")
    with _LOCK:
        _ACTIVE[device_id] = user_id
        _SESSION_APP[device_id] = target
        _MEDIA_ITEMS[device_id] = {"itemId": item_id, "tracks": tracks, "audio": audio, "subtitle": subtitle, "theme": theme,
            "title": title, "subtitleText": subtitle_text, "artwork": artwork, "url": url, "token": token,
            "position": position, "duration": (item.get("RunTimeTicks") or 0) / 10000000, "started": False,
            "device_id": device_id, "load_id": load_id, "user_id": user_id,
            "segments": segments, "episodes": episodes, "prefs": prefs, "skipped": set(),
            "report": {"ItemId": item_id, "MediaSourceId": (playback.get("MediaSources") or [{}])[0].get("Id"),
                       "PlaySessionId": playback.get("PlaySessionId"), "PlayMethod": "DirectPlay" if mode == "Direct Play" else "Transcode",
                       "CanSeek": True}}
    return {"ok": True, "device": cast.name, "state": "STARTING",
            "mode": mode, "receiver": target, "customReceiver": target != _DEFAULT_RECEIVER}


def switch_cast_episode(device_id, cast, entry, episode_id):
    if not any(x["id"] == episode_id for x in entry.get("episodes", [])):
        raise ValueError("Episode nicht in der aktuellen Serie verfügbar.")
    return start_cast_media(device_id, entry["user_id"], entry["token"], episode_id,
                            theme=entry.get("theme", "purple"), prefs=entry.get("prefs"), from_start=True)


def smart_cast_tick(device_id, cast):
    entry = _MEDIA_ITEMS.get(device_id)
    if not entry or not entry.get("observed"):
        return
    status = cast.media_controller.status
    state = getattr(status, "player_state", None)
    prefs = entry.get("prefs", {})
    if state == "PLAYING" and matches_cast_media(entry, status):
        position = getattr(status, "adjusted_current_time", None)
        if position is None:
            position = getattr(status, "current_time", 0) or 0
        segment = active_segment(entry, position)
        if segment and prefs.get("skipIntro" if segment["type"] == "intro" else "skipCredits"):
            skip_segment(cast, entry, segment["type"])
    if state == "IDLE" and getattr(status, "idle_reason", None) == "FINISHED" and prefs.get("autoNext"):
        media_session = getattr(status, "media_session_id", None)
        if not (matches_cast_media(entry, status) or (media_session is not None and media_session == entry.get("media_session"))):
            return
        following = next_episode(entry)
        if following:
            sync_cast_progress(device_id, cast, final=True)
            switch_cast_episode(device_id, cast, entry, following["id"])
            LOG.info("Cast autoplay next episode started")


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        LOG.info("%s %s", self.client_address[0], fmt % args)

    def answer(self, status, data):
        raw = json.dumps(data, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def input(self):
        size = int(self.headers.get("Content-Length", "0"))
        if size > _MAX_BODY or size < 0:
            raise ValueError("Ungültige Anfragegröße.")
        data = json.loads(self.rfile.read(size)) if size else {}
        if not isinstance(data, dict):
            raise ValueError("JSON-Objekt erforderlich.")
        return data

    def handle_request(self, method):
        if self.path not in ("/devices", "/status", "/connect", "/disconnect", "/play", "/control", "/tracks"):
            return self.answer(404, {"error": "Nicht gefunden."})
        token = self.headers.get("X-Velaris-Jellyfin-Token", "")
        if not token or len(token) > 512:
            return self.answer(401, {"error": "Jellyfin-Anmeldung erforderlich."})
        try:
            user = jellyfin_get("/Users/Me", token)
            user_id = user.get("Id")
            if not user_id:
                return self.answer(401, {"error": "Ungültiges Jellyfin-Profil."})
        except (HTTPError, URLError, OSError, ValueError):
            return self.answer(401, {"error": "Jellyfin-Anmeldung konnte nicht geprüft werden."})
        try:
            if method == "GET" and self.path == "/devices":
                return self.answer(200, {"devices": discover(force=True)})
            if method == "GET" and self.path == "/status":
                with _LOCK:
                    ids = [device_id for device_id, owner in _ACTIVE.items() if owner == user_id]
                results = []
                for device_id in ids:
                    with device_lock(device_id):
                        with _LOCK:
                            if _ACTIVE.get(device_id) != user_id:
                                continue
                            cast = _DEVICES.get(device_id)
                        if cast is None or not session_alive(device_id, cast):
                            forget_session(device_id)
                            continue
                        status = cast.media_controller.status
                        persistent = device_id in _PERSISTENT
                        results.append({"deviceId": device_id, "name": cast.name,
                                        "connected": True, "persistent": persistent,
                                        "receiver": receiver_app(cast),
                                        "state": getattr(status, "player_state", None) or ("IDLE" if persistent else "UNKNOWN"),
                                        "idleReason": getattr(status, "idle_reason", None),
                                        "position": getattr(status, "adjusted_current_time", None) or getattr(status, "current_time", None) or 0,
                                        "itemId": _MEDIA_ITEMS.get(device_id, {}).get("itemId"),
                                        "title": _MEDIA_ITEMS.get(device_id, {}).get("title"),
                                        "subtitleText": _MEDIA_ITEMS.get(device_id, {}).get("subtitleText"),
                                        "artwork": _MEDIA_ITEMS.get(device_id, {}).get("artwork"),
                                        "duration": getattr(status, "duration", None) or _MEDIA_ITEMS.get(device_id, {}).get("duration", 0),
                                        "tracks": _MEDIA_ITEMS.get(device_id, {}).get("tracks", []),
                                        "episodes": _MEDIA_ITEMS.get(device_id, {}).get("episodes", []),
                                        "nextEpisode": next_episode(_MEDIA_ITEMS.get(device_id, {})),
                                        "segment": active_segment(_MEDIA_ITEMS.get(device_id, {}), getattr(status, "adjusted_current_time", None) or getattr(status, "current_time", 0) or 0),
                                        "prefs": _MEDIA_ITEMS.get(device_id, {}).get("prefs", {}),
                                        "audio": _MEDIA_ITEMS.get(device_id, {}).get("audio"),
                                        "subtitle": _MEDIA_ITEMS.get(device_id, {}).get("subtitle")})
                return self.answer(200, {"sessions": results})
            if method != "POST":
                return self.answer(405, {"error": "Methode nicht erlaubt."})
            data = self.input()
            device_id = str(data.get("deviceId", ""))
            if not device_id or len(device_id) > 80:
                raise ValueError("Ungültige Chromecast-ID.")
            if self.path == "/connect":
                with owner_lock(user_id):
                    with device_lock(device_id):
                        device_for(device_id, user_id, allow_new=True)
                    release_other_sessions(user_id, device_id)
                    with device_lock(device_id):
                        cast = connected_cast(device_id, user_id)
                        target = launch_receiver(cast, device_id)
                        with _LOCK:
                            _ACTIVE[device_id] = user_id
                            _PERSISTENT.add(device_id)
                            _SESSION_APP[device_id] = target
                        return self.answer(200, {"ok": True, "device": cast.name,
                                                 "deviceId": device_id, "receiver": target,
                                                 "customReceiver": target != _DEFAULT_RECEIVER})
            if self.path == "/disconnect":
                with owner_lock(user_id), device_lock(device_id):
                    with _LOCK:
                        owner = _ACTIVE.get(device_id)
                        cast = _DEVICES.get(device_id)
                    if owner is not None and owner != user_id:
                        raise PermissionError("Dieses Gerät wird von einem anderen Profil verwendet.")
                    if owner == user_id and cast is not None and session_alive(device_id, cast):
                        sync_cast_progress(device_id, cast, final=True)
                        cast.quit_app()
                    if owner == user_id:
                        forget_session(device_id)
                    return self.answer(200, {"ok": True})
            if self.path in ("/play", "/tracks"):
                with owner_lock(user_id), device_lock(device_id):
                    cast = device_for(device_id, user_id, allow_new=True)
                    previous = _MEDIA_ITEMS.get(device_id, {})
                    changing = self.path == "/tracks"
                    if changing:
                        device_for(device_id, user_id)
                        if not previous or getattr(cast.media_controller.status, "player_state", None) not in ("PLAYING", "PAUSED", "BUFFERING"):
                            raise ValueError("Keine aktive Medienquelle.")
                    item_id = str(previous.get("itemId") if changing else data.get("itemId", ""))
                    audio = data.get("audio", previous.get("audio") if changing else None)
                    subtitle = data.get("subtitle", previous.get("subtitle") if changing else None)
                    theme = data.get("theme", previous.get("theme", "purple"))
                    if not isinstance(theme, str) or theme not in _THEMES:
                        theme = "purple"
                    if any(v is not None and (type(v) is not int or v < -1 or v > 10000) for v in (audio, subtitle)):
                        raise ValueError("Ungültige Spur.")
                    if audio == -1:
                        raise ValueError("Ungültige Audiospur.")
                    if len(item_id) != 32 or not all(c in "0123456789abcdefABCDEF" for c in item_id):
                        raise ValueError("Ungültige Jellyfin-Medien-ID.")
                    prefs = data.get("prefs", previous.get("prefs", {}))
                    return self.answer(200, start_cast_media(device_id, user_id, token, item_id, audio, subtitle,
                                                            theme, prefs, changing))

            if self.path == "/control":
                with owner_lock(user_id), device_lock(device_id):
                    cast = device_for(device_id, user_id)
                    action = data.get("action")
                    entry = _MEDIA_ITEMS.get(device_id, {})
                    if action in ("nextEpisode", "episode"):
                        following = next_episode(entry) if action == "nextEpisode" else {"id": data.get("itemId")}
                        if not following or not entry.get("observed"):
                            raise ValueError("Keine nächste Episode verfügbar.")
                        return self.answer(200, switch_cast_episode(device_id, cast, entry, following["id"]))
                    elif action in ("skipIntro", "skipCredits"):
                        if not skip_segment(cast, entry, "intro" if action == "skipIntro" else "credits"):
                            raise ValueError("Kein überspringbares Segment aktiv.")
                    elif action == "prefs":
                        if not entry:
                            raise ValueError("Keine aktive Wiedergabe.")
                        entry["prefs"] = playback_prefs(data.get("prefs"))
                    elif action == "pause":
                        cast.media_controller.pause()
                        refresh_cast_status(cast)
                    elif action == "resume":
                        cast.media_controller.play()
                    elif action == "stop":
                        sync_cast_progress(device_id, cast, final=True)
                        cast.media_controller.stop()
                        if device_id not in _PERSISTENT:
                            forget_session(device_id)
                    elif action == "seek":
                        position = float(data.get("position", 0))
                        if not 0 <= position <= 86400:
                            raise ValueError("Ungültige Position.")
                        cast.media_controller.seek(position)
                        refresh_cast_status(cast)
                    else:
                        raise ValueError("Unbekannter Wiedergabebefehl.")
                    return self.answer(200, {"ok": True})
            return self.answer(404, {"error": "Nicht gefunden."})
        except ReceiverLaunchError as exc:
            return self.answer(502, {"error": str(exc)})
        except RuntimeError as exc:
            LOG.warning("Cast runtime failure: %s", type(exc).__name__)
            return self.answer(502, {"error": "Cast-Vorgang fehlgeschlagen. Verbindung und Jellyfin prüfen."})
        except (ValueError, TypeError) as exc:
            return self.answer(400, {"error": str(exc)})
        except PermissionError as exc:
            return self.answer(403, {"error": str(exc)})
        except Exception as exc:
            LOG.warning("Cast operation failed: %s", type(exc).__name__)
            return self.answer(502, {"error": "Chromecast nicht erreichbar oder Wiedergabe abgelehnt."})

    def do_GET(self):
        self.handle_request("GET")

    def do_POST(self):
        self.handle_request("POST")


if __name__ == "__main__":
    LOG.info("Velaris Cast Bridge listening on port %s", PORT)
    threading.Thread(target=progress_worker, daemon=True, name="cast-progress").start()
    ThreadingHTTPServer((BIND, PORT), Handler).serve_forever()
