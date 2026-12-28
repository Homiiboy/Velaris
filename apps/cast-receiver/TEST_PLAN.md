# Cast acceptance plan

Status: software checks configured in GitHub Actions; results not yet confirmed. Hardware not executed. Software checks and hardware acceptance are separate.

## Software checks
From repository root:
- node --check apps/cast-receiver/receiver.js
- node --test apps/cast-receiver/receiver.test.cjs
- python -m unittest discover -s apps/web/cast-bridge -p test_server.py -v
- node --check apps/web/cast-bridge.js
- node --check apps/web/cast9.js
- node --check apps/web/main.js
- python -m py_compile apps/web/cast-bridge/server.py
- cd apps/mobile && npm ci && npm run typecheck

## Registration
Host only apps/cast-receiver on HTTPS reachable by the receiver. Register a Custom Web Receiver at https://cast.google.com/publish and register test devices as required. Set VELARIS_CAST_APP_ID in apps/web/.env; rebuild bridge. Set receiverAppId in apps/mobile/app.json and rebuild native clients. Desktop direct SDK path in apps/web/cast9.js uses its own receiver ID; configure that too for direct SDK testing. Never publish Jellyfin credentials or expose bridge endpoints to the public Internet.

## Separate hardware run
- Connect from home with no media; verify logo and correct receiver ID.
- Play movie and episode; verify direct play and HLS, receiver network access and CORS.
- Pause/resume, seek ±10 s, change audio/subtitles while paused and playing; verify position and actual track.
- Pause an HLS transcode, resume after a long pause and check picture/audio synchronization at the same position. Repeat from the TV remote.
- Interrupt the sender network connection, reconnect and verify the existing receiver session is retained. Explicitly disconnect, select the same item again and verify the saved position.
- End naturally, stop manually, invalid stream; verify standby and subsequent playback.
- Disconnect explicitly; verify receiver exits.
- Test PWA background/foreground, Wi-Fi loss, device switch, separate profiles and logout.
- Test Android/iOS build, standard receiver fallback, Google TV and older Chromecast; verify no local playback during Cast.
- Check overlay overlap with CAF, remote focus, title and theme, 10-second hide.
- Check Jellyfin progress after stop/end and media changes.
- Reproduce thread-start error and repeat connect/disconnect ten times.
- Record device, firmware, app commit, result and logs (redact tokens).

Release gate: pass software checks and hardware acceptance; no claim of stable until then.
