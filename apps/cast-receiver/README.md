# Velaris Cast Receiver – Phase 1–8

<p align="center">
  <img src="../../assets/logos/VelarisWordmark.svg" alt="Velaris – Cinema" width="480" />
</p>

Experimental custom Google Cast Web Receiver, separate from the current Velaris 5.0.0 senders. The receiver retains its own existing idle artwork. Standard CAF playback UI with Velaris launch and idle artwork. When a registered receiver enters IDLE, CAF displays the branded standby artwork. Senders now target the registered custom receiver ID `8D3B0BB9` for authorized-device testing.

## Preview
From the repository root:
```sh
python3 -m http.server 8090 --directory apps/cast-receiver
```
Open http://localhost:8090/?preview=1 in a browser. This is a visual preview, not a Cast connection.

## Device setup (hardware testing pending)
The receiver is deployed at https://velaris-cast-reciever.web.app/ using Firebase Hosting. Do not expose Jellyfin or the Cast Bridge publicly just to host these files. Register a Custom Web Receiver in https://cast.google.com/publish and register the test device before using an unpublished receiver. The registered application ID is `8D3B0BB9`; it is unpublished. A phone's Tailscale connection does not automatically make the receiver URL reachable by Chromecast.

## Phase 3 — persistent bridge session
The Web/PWA bridge now exposes authenticated POST /connect and /disconnect, GET /status, and retains explicitly connected sessions when media is stopped. The home Cast dialog connects before media selection; normal movie/episode play routes to the selected persistent session. The header indicates the account's active session. Closing the dialog does not disconnect. Docker Compose defaults VELARIS_CAST_APP_ID to 8D3B0BB9. An explicitly empty override in apps/web/.env selects the standard receiver. Rebuild the bridge after changes. Never expose the bridge publicly. Native sender integration, end-of-media behavior, lifecycle races and hardware tests are pending.

## Phase 4 — native senders
The shared Android/iOS header now includes the native CastButton. The existing remote media client is reused in the player, with local autoplay/reporting suppressed during Cast and remote pause/resume/stop plus load retry. The native app now uses 8D3B0BB9; setting receiverAppId in app.json requires a new native build. Native lifecycle, remote progress and device tests remain pending.

## Phase 5 — Web/PWA lifecycle
Foreground polling, visibility/online refresh, deduplicated status requests, guarded controls, account-scoped indicators and serialized bridge device switches. Logout attempts to disconnect the account's sessions; profile selection stops monitoring without automatically stopping playback. A lost receiver requires explicit reconnection. No physical or runtime validation yet.

## Phase 6 — standby lifecycle
Explicit standby overlay follows CAF IDLE, LOAD and playback events. Sender status distinguishes media end, stop and errors; standard SDK shutdown still applies.

## Phase 7 — playback polish
Read-only TV overlay with title, subtitle, progress, elapsed/duration, pause/loading indicators and ten-second visibility timeout during playback. Native and bridge controls use ten-second seeks. Receiver supports a whitelisted theme name in media customData; senders pass theme on LOAD; bridge track selection reloads Jellyfin streams, native selection uses advertised Cast tracks. CAF retains its own transport UI; exact visual parity and overlap require device testing.

## Phase 8 — software review
Added request validation, stale state cleanup, pause preservation, receiver lifecycle mocks and bridge regression tests. GitHub Actions runs syntax checks, offline tests and mobile typecheck. CI results must be confirmed before release. See [test plan](TEST_PLAN.md) for registration and separate hardware acceptance.

No credentials are embedded. The registered receiver is deployed and configured in senders; hardware tests are pending. The [Cast software checks](https://github.com/Homiiboy/Velaris/actions/runs/52328035767) passed on December 28, 2026, following the Web/PWA pause/resume/reconnection fixes.
