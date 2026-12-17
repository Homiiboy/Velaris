"""Pure playback selection regression tests; does not need a live Chromecast."""
import importlib.util
from pathlib import Path
import sys
import types
import unittest
from unittest.mock import patch

sys.modules.setdefault("pychromecast", types.ModuleType("pychromecast"))
spec = importlib.util.spec_from_file_location(
    "velaris_cast_server", Path(__file__).with_name("server.py")
)
bridge = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bridge)
bridge.JELLYFIN_LOCAL = "http://127.0.0.1:8097"
bridge.JELLYFIN_CAST = "http://192.168.0.74:8097"
ITEM = "a" * 32
TOKEN = "test-secret-do-not-log"


class CastPlaybackTests(unittest.TestCase):
    def test_mp4_direct_when_cast_codec_supported(self):
        info = {"MediaSources": [{
            "Id": "source-1", "Container": "mp4", "SupportsDirectPlay": True,
            "MediaStreams": [
                {"Type": "Video", "Codec": "h264"},
                {"Type": "Audio", "Codec": "aac"},
            ],
        }]}
        url, mime, mode = bridge.cast_media_source(ITEM, TOKEN, info)
        self.assertEqual(mime, "video/mp4")
        self.assertIn("MediaSourceId=source-1", url)
        self.assertIn("Static=true", url)
        self.assertIn("api_key=" + TOKEN, url)
        self.assertIn("Direct Play", mode)

    def test_unsupported_codec_uses_negotiated_hls(self):
        info = {"MediaSources": [{
            "Id": "source-2", "Container": "mkv",
            "TranscodingUrl": "/Videos/" + ITEM +
                "/master.m3u8?MediaSourceId=source-2&PlaySessionId=ps-1",
            "MediaStreams": [{"Type": "Video", "Codec": "hevc"}],
        }]}
        url, mime, mode = bridge.cast_media_source(ITEM, TOKEN, info)
        self.assertEqual(mime, "application/vnd.apple.mpegurl")
        self.assertTrue(url.startswith(bridge.JELLYFIN_CAST))
        self.assertIn("MediaSourceId=source-2", url)
        self.assertIn("PlaySessionId=ps-1", url)
        self.assertIn("api_key=" + TOKEN, url)
        self.assertIn("HLS", mode)

    def test_hls_fallback_carries_source_and_session(self):
        info = {"MediaSources": [{"Id": "xyz", "Container": "mkv"}],
                "PlaySessionId": "session-1"}
        url, mime, _ = bridge.cast_media_source(ITEM, TOKEN, info)
        self.assertEqual(mime, "application/vnd.apple.mpegurl")
        self.assertIn("MediaSourceId=xyz", url)
        self.assertIn("PlaySessionId=session-1", url)
        self.assertIn("TranscodingContainer=ts", url)

    def test_external_stream_never_receives_token(self):
        info = {"MediaSources": [{
            "Container": "mkv",
            "TranscodingUrl": "https://external.example.invalid/master.m3u8"
        }]}
        with self.assertRaises(RuntimeError):
            bridge.cast_media_source(ITEM, TOKEN, info)

    def test_disallowed_transcoding_fails_explicitly(self):
        info = {"MediaSources": [{
            "Container": "mkv", "SupportsTranscoding": False
        }]}
        with self.assertRaisesRegex(RuntimeError, "kein Transcoding"):
            bridge.cast_media_source(ITEM, TOKEN, info)



class CastDiscoveryLifecycleTests(unittest.TestCase):
    """Regression for stopped Zeroconf loop before /play."""

    def setUp(self):
        bridge.stop_discovery()

    def tearDown(self):
        bridge.stop_discovery()

    def test_keeps_browser_alive_and_reuses_cast_instances(self):
        class FakeCast:
            uuid = "device-uuid"
            name = "Wohnzimmer TV"
            cast_info = types.SimpleNamespace(model_name="Google TV")
            socket_client = types.SimpleNamespace(is_alive=lambda: False)

        class FakeBrowser:
            def __init__(self):
                self.stop_count = 0

            def stop_discovery(self):
                self.stop_count += 1

        browser = FakeBrowser()
        cast = FakeCast()
        calls = []

        def mock_discover(**kwargs):
            calls.append(kwargs)
            self.assertFalse(kwargs["blocking"])
            self.assertIsNotNone(kwargs["callback"])
            kwargs["callback"](cast)
            return browser

        with patch.object(bridge.pychromecast, "get_chromecasts", mock_discover, create=True):
            first = bridge.discover(force=True)
            second = bridge.discover(force=True)
            self.assertEqual(len(calls), 1, "Repeat device listing must reuse browser")
            self.assertEqual(first, second)
            self.assertEqual(first[0]["name"], "Wohnzimmer TV")
            self.assertEqual(browser.stop_count, 0, "Never stop Zeroconf before cast.wait")
            self.assertIs(bridge.device_for("device-uuid", "profile", allow_new=True), cast)

        bridge.stop_discovery()
        self.assertEqual(browser.stop_count, 1, "Stop mDNS when the bridge shuts down")

    def test_browser_callback_tracks_devices_discovered_later(self):
        class FakeBrowser:
            def stop_discovery(self):
                pass

        callbacks = []

        def mock_discover(**kwargs):
            callbacks.append(kwargs["callback"])
            return FakeBrowser()

        with patch.object(bridge.pychromecast, "get_chromecasts", mock_discover, create=True):
            with patch.object(bridge._DISCOVERY_READY, "wait", return_value=False):
                self.assertEqual(bridge.discover(force=True), [])
            cast = types.SimpleNamespace(
                uuid="later-device", name="Schlafzimmer",
                cast_info=types.SimpleNamespace(model_name="Chromecast"),
                socket_client=types.SimpleNamespace(is_alive=lambda: False),
            )
            callbacks[0](cast)
            self.assertEqual(bridge.discover(force=True)[0]["id"], "later-device")


class CastSessionTests(unittest.TestCase):
    def tearDown(self):
        bridge.stop_discovery()

    def test_track_selection(self):
        info = {"MediaSources": [{"Id":"source","Container":"mp4"}]}
        url, mime, _ = bridge.cast_media_source(ITEM, TOKEN, info, 2, 3)
        self.assertIn("AudioStreamIndex=2", url)
        self.assertIn("SubtitleStreamIndex=3", url)
        self.assertIn("SubtitleMethod=Encode", url)
        self.assertEqual(mime, "application/vnd.apple.mpegurl")

    def test_subtitle_off(self):
        info = {"MediaSources": [{"Id":"source","Container":"mp4"}]}
        url, _, _ = bridge.cast_media_source(ITEM, TOKEN, info, None, -1)
        self.assertIn("SubtitleStreamIndex=-1", url)
        self.assertNotIn("SubtitleMethod=Encode", url)

    def test_owner_isolation_and_stale_cleanup(self):
        cast = types.SimpleNamespace(socket_client=types.SimpleNamespace(is_alive=lambda: True, disconnect=lambda **kw: None),
                                     status=types.SimpleNamespace(app_id="CC1AD845"))
        bridge._DEVICES["test"] = cast
        bridge._ACTIVE["test"] = "alice"
        bridge._SESSION_APP["test"] = "CC1AD845"
        bridge._PERSISTENT.add("test")
        bridge._MEDIA_ITEMS["test"] = {"itemId": ITEM}
        self.assertIs(bridge.device_for("test", "alice"), cast)
        with self.assertRaises(PermissionError):
            bridge.device_for("test", "bob", True)
        cast.status.app_id = "OTHER"
        self.assertIs(bridge.device_for("test", "bob", True), cast)
        self.assertNotIn("test", bridge._PERSISTENT)
        self.assertNotIn("test", bridge._MEDIA_ITEMS)
        bridge._DEVICES.clear()



class CastProgressTests(unittest.TestCase):
    def test_progress_and_completion(self):
        entry = {"report": {"ItemId": ITEM}, "token": TOKEN, "url": "stream",
                 "position": 0, "duration": 120, "started": False}
        bridge._MEDIA_ITEMS["progress-test"] = entry
        status = types.SimpleNamespace(content_id="stream", player_state="PLAYING",
                                       adjusted_current_time=42, idle_reason=None)
        cast = types.SimpleNamespace(media_controller=types.SimpleNamespace(status=status))
        try:
            with patch.object(bridge, "report_cast", return_value=True) as report:
                bridge.sync_cast_progress("progress-test", cast)
                self.assertEqual(entry["position"], 42)
                self.assertEqual([x.args[1] for x in report.call_args_list], ["", "/Progress"])
                status.player_state = "IDLE"
                status.idle_reason = "FINISHED"
                bridge.sync_cast_progress("progress-test", cast)
                self.assertEqual(report.call_args.args[1:3], ("/Stopped", 120))
                self.assertNotIn("progress-test", bridge._MEDIA_ITEMS)
        finally:
            bridge._MEDIA_ITEMS.pop("progress-test", None)

    def test_unrelated_stream_does_not_report(self):
        bridge._MEDIA_ITEMS["progress-test"] = {"report": {"ItemId": ITEM}, "url": "expected", "started": False}
        cast = types.SimpleNamespace(media_controller=types.SimpleNamespace(status=types.SimpleNamespace(
            content_id="other", player_state="PLAYING")))
        try:
            with patch.object(bridge, "report_cast") as report:
                bridge.sync_cast_progress("progress-test", cast)
                report.assert_not_called()
        finally:
            bridge._MEDIA_ITEMS.pop("progress-test", None)


class CastProgressIdentityTests(unittest.TestCase):
    def test_normalized_stream_and_conflicting_session(self):
        base = bridge.JELLYFIN_CAST + "/Videos/" + ITEM + "/stream.mp4"
        entry = {"url": base + "?api_key=secret&PlaySessionId=abc&MediaSourceId=src"}
        status = types.SimpleNamespace(content_id=base + "?MediaSourceId=src&PlaySessionId=abc")
        self.assertTrue(bridge.matches_cast_media(entry, status))
        status.content_id = base + "?PlaySessionId=other"
        self.assertFalse(bridge.matches_cast_media(entry, status))
        status.content_id = "http://other.invalid" + "/Videos/" + ITEM + "/stream.mp4"
        self.assertFalse(bridge.matches_cast_media(entry, status))

    def test_load_marker_prevents_stale_session_match(self):
        entry = {"url": "stream", "load_id": "new"}
        status = types.SimpleNamespace(content_id="stream", media_custom_data={"velarisLoadId": "old"})
        self.assertFalse(bridge.matches_cast_media(entry, status))
        status.media_custom_data["velarisLoadId"] = "new"
        self.assertTrue(bridge.matches_cast_media(entry, status))

    def test_zero_position_and_final_retry(self):
        entry = {"report": {"ItemId": ITEM}, "token": TOKEN, "url": "stream",
                 "position": 42, "duration": 120, "started": False}
        status = types.SimpleNamespace(content_id="stream", player_state="PAUSED",
                                       adjusted_current_time=0, current_time=42)
        cast = types.SimpleNamespace(media_controller=types.SimpleNamespace(status=status))
        with patch.dict(bridge._MEDIA_ITEMS, {"retry": entry}):
            with patch.object(bridge, "report_cast", side_effect=[False, True, True]) as report:
                bridge.sync_cast_progress("retry", cast)
                self.assertEqual(entry["position"], 0)
                bridge.sync_cast_progress("retry", cast, final=True)
                self.assertEqual(report.call_args.args[1:3], ("/Stopped", 0))

    def test_auth_is_stable_and_device_specific(self):
        first = bridge.cast_auth(TOKEN, "device-a")
        self.assertEqual(first, bridge.cast_auth(TOKEN, "device-a"))
        self.assertNotEqual(first, bridge.cast_auth(TOKEN, "device-b"))
        self.assertNotIn(TOKEN, first["X-Emby-Authorization"])


class SmartCastTests(unittest.TestCase):
    def test_next_episode_across_seasons(self):
        entry = {"itemId": "a", "episodes": [{"id": "a", "season": 1}, {"id": "b", "season": 2}]}
        self.assertEqual(bridge.next_episode(entry)["id"], "b")
        entry["itemId"] = "b"
        self.assertIsNone(bridge.next_episode(entry))

    def test_segments_normalized_and_filtered(self):
        with patch.object(bridge, "jellyfin_get", return_value={"Items": [
            {"Type": "Intro", "StartTicks": 0, "EndTicks": 100000000},
            {"Type": "Outro", "StartTicks": 200000000, "EndTicks": 300000000},
            {"Type": "Preview", "StartTicks": 0, "EndTicks": 1}]}):
            self.assertEqual(bridge.load_segments(ITEM, TOKEN), [
                {"type": "intro", "start": 0, "end": 10},
                {"type": "credits", "start": 20, "end": 30}])

    def test_skip_only_active_matching_segment_once(self):
        entry = {"url": "stream", "segments": [{"type": "intro", "start": 0, "end": 10}], "duration": 120}
        status = types.SimpleNamespace(content_id="stream", player_state="PLAYING", adjusted_current_time=4)
        calls = []
        cast = types.SimpleNamespace(media_controller=types.SimpleNamespace(status=status, seek=calls.append))
        self.assertFalse(bridge.skip_segment(cast, entry, "credits"))
        self.assertTrue(bridge.skip_segment(cast, entry, "intro"))
        self.assertFalse(bridge.skip_segment(cast, entry, "intro"))
        self.assertEqual(calls, [10])

    def test_autoplay_only_on_matching_finished_session(self):
        entry = {"url": "stream", "itemId": "a", "episodes": [{"id": "a"}, {"id": "b"}],
                 "observed": True, "prefs": {"autoNext": True}, "media_session": 7}
        status = types.SimpleNamespace(content_id="stream", player_state="IDLE", idle_reason="CANCELLED", media_session_id=7)
        cast = types.SimpleNamespace(media_controller=types.SimpleNamespace(status=status))
        with patch.dict(bridge._MEDIA_ITEMS, {"smart": entry}):
            with patch.object(bridge, "sync_cast_progress") as sync, patch.object(bridge, "switch_cast_episode") as switch:
                bridge.smart_cast_tick("smart", cast)
                switch.assert_not_called()
                status.idle_reason = "FINISHED"
                bridge.smart_cast_tick("smart", cast)
                sync.assert_called_once_with("smart", cast, final=True)
                switch.assert_called_once_with("smart", cast, entry, "b")

    def test_episode_selection_rejects_unrelated_id(self):
        with self.assertRaises(ValueError):
            bridge.switch_cast_episode("smart", None, {"episodes": [{"id": "a"}]}, "other")

    def test_preferences_require_boolean(self):
        self.assertEqual(bridge.playback_prefs({"autoNext": "true", "skipIntro": True}),
                         {"autoNext": False, "skipIntro": True, "skipCredits": False})


class ReceiverFallbackTests(unittest.TestCase):
    def make_cast(self, rejected=()):
        cast = types.SimpleNamespace(status=types.SimpleNamespace(app_id=None),
                                     socket_client=types.SimpleNamespace(is_alive=lambda: True))
        calls = []
        def start(app_id, timeout):
            calls.append(app_id)
            if app_id in rejected:
                raise RuntimeError("launch rejected")
            cast.status.app_id = app_id
        cast.start_app = start
        return cast, calls

    def test_custom_receiver_success(self):
        cast, calls = self.make_cast()
        with patch.object(bridge, "_RECEIVER_ID", "8D3B0BB9"):
            self.assertEqual(bridge.launch_receiver(cast), "8D3B0BB9")
        self.assertEqual(calls, ["8D3B0BB9"])

    def test_custom_rejected_uses_default(self):
        cast, calls = self.make_cast(("8D3B0BB9",))
        with patch.object(bridge, "_RECEIVER_ID", "8D3B0BB9"):
            self.assertEqual(bridge.launch_receiver(cast), "CC1AD845")
        self.assertEqual(calls, ["8D3B0BB9", "CC1AD845"])

    def test_active_fallback_is_preserved(self):
        cast, calls = self.make_cast()
        cast.status.app_id = "CC1AD845"
        with patch.object(bridge, "_RECEIVER_ID", "8D3B0BB9"), patch.dict(bridge._SESSION_APP, {"test": "CC1AD845"}):
            self.assertEqual(bridge.launch_receiver(cast, "test"), "CC1AD845")
        self.assertEqual(calls, [])

    def test_both_fail_with_explicit_error(self):
        cast, calls = self.make_cast(("8D3B0BB9", "CC1AD845"))
        with patch.object(bridge, "_RECEIVER_ID", "8D3B0BB9"):
            with self.assertRaises(bridge.ReceiverLaunchError):
                bridge.launch_receiver(cast)
        self.assertEqual(calls, ["8D3B0BB9", "CC1AD845"])

    def test_default_only(self):
        cast, calls = self.make_cast()
        with patch.object(bridge, "_RECEIVER_ID", "CC1AD845"):
            self.assertEqual(bridge.launch_receiver(cast), "CC1AD845")
        self.assertEqual(calls, ["CC1AD845"])


if __name__ == "__main__":
    unittest.main()
