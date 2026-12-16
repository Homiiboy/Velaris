# Velaris Cast Receiver – Phase 1/2

Experimental custom Google Cast Web Receiver, separate from the existing 4.0.0 senders. Standard CAF playback UI with Velaris launch and idle artwork. When a registered receiver enters IDLE, CAF displays the branded standby artwork. Existing sender application IDs are deliberately unchanged.

## Preview
From the repository root:
```sh
python3 -m http.server 8090 --directory apps/cast-receiver
```
Open http://localhost:8090/?preview=1 in a browser. This is a visual preview, not a Cast connection.

## Device setup (pending)
Host this directory as static files at an HTTPS URL reachable directly by the Chromecast. Do not expose Jellyfin or the Cast Bridge publicly just to host these files. Register a Custom Web Receiver in https://cast.google.com/publish and register the test device before using an unpublished receiver. Obtain the actual application ID before changing sender configuration. A phone's Tailscale connection does not automatically make the receiver URL reachable by Chromecast.

## Next phases
3. Persistent sender connection and explicit disconnect.
4. Native Android/iOS sender integration.
5. Web/PWA bridge integration, account isolation and session lifecycle.
6. Verify stop, end of media, errors and return to idle without disconnect.
7. Polish receiver playback UI.
8. Test on Chromecast and Google TV, including HLS, direct play, CORS and network reachability.

No credentials are embedded, no application ID is fabricated, and no existing sender is switched to this receiver. This is unregistered, undeployed source code; hardware tests are pending.
