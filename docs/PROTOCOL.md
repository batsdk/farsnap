# Farsnap Link Protocol — v1 (draft)

Platform-neutral contract between two Farsnap devices (Android ↔ Android, iOS ↔ iOS, Android ↔ iOS).
No internet, no servers, no accounts. Everything below must be implementable with only
platform networking APIs: Android `java.net` / `NsdManager` / `WifiManager`, iOS `Network.framework` / Bonjour / `NEHotspotConfiguration`.

## 1. Roles

| Role | Does |
|------|------|
| **Camera** | Owns the camera. Streams preview, executes commands, captures, sends media. Acts as TCP server. |
| **Remote** | Shows preview, sends commands, receives media. Acts as TCP client. |

Either platform can take either role.

## 2. Getting on the same network

Two paths, tried in this order:

1. **Same Wi-Fi** — Camera advertises Bonjour/NSD service `_farsnap._tcp` (TXT: `v=1`, `name=<device name>`, `id=<uuid>`). Remote browses and lists cameras.
2. **No router (QR pairing)** — one phone creates a hotspot, other joins via QR:
   - Android host: Wi-Fi Direct group (`WifiP2pManager.createGroup`), owner at `192.168.49.1`. Remotes join it as a plain WPA2 network.
   - iOS cannot create a hotspot programmatically. If iOS is involved, the **Android side always hosts**, whatever its role. iOS ↔ iOS falls back to Personal Hotspot (manual) or same Wi-Fi.
   - Joining: Android `WifiNetworkSpecifier` (API 29+) / `WifiManager` legacy; iOS `NEHotspotConfiguration`.

## 3. QR / pairing URI

The device showing the QR is the hotspot host (path 2) or the Camera (path 1).
The QR payload is a `farsnap://pair` link, so a system camera app can open Farsnap directly.
Remote: if `ssid` is present, join it (Android `WifiNetworkSpecifier`, iOS `NEHotspotConfiguration`), bind sockets to that network, then try each `host`. If the join fails, still try the hosts on the current network.

```
farsnap://pair?v=1&role=camera&host=192.168.49.1,192.168.8.103&port=47820&code=482913&ssid=DIRECT-fs-Farsnap-8751&pass=dwuvr4n2d5bh&sec=wpa2&name=SM-F731B
```

| Param | Required | Meaning |
|-------|----------|---------|
| `v` | yes | Protocol major version |
| `role` | yes | Role of the device showing the QR |
| `host` | when showing device is Camera | Comma-separated addresses to try in order (Wi-Fi Direct owner first, then LAN) |
| `port` | when showing device is Camera | TCP port |
| `name` | no | Camera's device name, for "Joining …" UI |
| `code` | yes | 6-digit one-time pairing code |
| `ssid`, `pass`, `sec` | path 2 only | Hotspot credentials (`sec`: `wpa2` / `wpa3`) |

When the QR is shown by a Remote that hosts the hotspot, the Camera joins and then advertises via Bonjour/NSD on that network (path 1 flow).

## 4. Transport

Single TCP connection, default port `47820` (fall back to any free port; real port is advertised).
All integers big-endian.

```
+--------+-----------+-------------------+
| type:1 | length:4  | payload:length    |
+--------+-----------+-------------------+
```

| Type | Name | Payload |
|------|------|---------|
| `0x01` | CONTROL | UTF-8 JSON object (§5) |
| `0x02` | PREVIEW_FRAME | `seq:4` `rotation:2` (degrees) + JPEG bytes |
| `0x03` | MEDIA_CHUNK | `transferId:4` `offset:8` + bytes |
| `0x04` | PING | empty; peer answers `0x05` |
| `0x05` | PONG | empty |

Max frame payload: 4 MiB. Larger media is split into MEDIA_CHUNKs.

Preview frames, the saved photo and the camera phone's own viewfinder all share one aspect ratio (`ratio`), cropped to the same viewport, so every screen frames the shot identically.

Preview v1 = JPEG frames (simple, decodes everywhere). Remote acks frames (`preview.ack`) and Camera
keeps at most 2 unacked frames in flight → natural back-pressure on slow links. v2 may add H.264.

Adaptive quality (Camera side): frames are scaled to a ladder of long-side/JPEG-quality steps
(1280/80 → 960/75 → 800/70 → 640/65 → 480/55 → 320/45). Every ~1 s the Camera averages ack round-trip
time: > 250 ms steps down at once, < 120 ms for 3 windows in a row steps up. Each connection starts at
800/70. Remotes need no logic beyond acking promptly; they just display whatever size arrives.

## 5. Control messages

JSON, every message has `"t"` (type). Requests may carry `"id"` (int); replies echo it.

### Handshake (first frames, must complete before anything else)
```json
→ {"t":"hello","v":1,"role":"remote","name":"Pixel 9","id":"<uuid>","platform":"android","code":"482913"}
← {"t":"welcome","v":1,"name":"iPhone 16","id":"<uuid>","platform":"ios","token":"<base64, 32 bytes>"}
← {"t":"reject","reason":"bad_code"|"version"|"busy"}
```
- **Code pairing** (`code` matches this camera session's QR): camera answers `welcome` with a fresh random
  `token`, and both sides store it (camera: by remote `id`; remote: by camera `id`, plus the QR's network details).
- **Remembered remote** (no or stale `code`, but the camera has a token for this remote `id`):
  ```json
  ← {"t":"auth.challenge","nonce":"<base64, 16 bytes>"}
  → {"t":"auth.response","mac":"<base64 HMAC-SHA256(key = token, msg = nonce)>"}
  ← {"t":"welcome", ...}            (no token; the stored one stays valid)
  ```
  The token itself crosses the network only once, inside the WPA2-protected Wi-Fi Direct group.
- Anything else → `reject: bad_code`.

The QR carries the camera's `id` so a remote can look up its token. The camera keeps the same Wi-Fi Direct
SSID/passphrase across sessions, so remembered network details stay valid.

### Keep-alive and reconnect
Both sides send `PING` every 2 s and close the link after 6 s without receiving anything (TCP alone can take
minutes to notice a frozen or vanished peer). After a drop the remote reconnects on its own with the
remembered token, rejoining the Wi-Fi Direct group first if it was lost, for about a minute.

### Capabilities (`caps`, sent in `welcome` and on camera switch)
```json
{"lenses":["back","front"],"lens":"back","zoom":{"min":0.5,"max":10},"exposure":{"min":-2,"max":2,"step":0.33},
 "flash":["off","on","auto","torch"],"night":true,"video":{"res":["720p","1080p","4k"],"fps":[30,60]}}
```

### Remote → Camera
| `t` | Fields |
|-----|--------|
| `preview.ack` | `seq` |
| `preview` | `on` (bool). Remote app hidden → `false`: camera stops sending frames until `true` |
| `capture.photo` | `id`, `timer` (s, 0–10), `burst` (count, default 1) |
| `video.start` / `video.stop` | `id` |
| `set` | any of: `lens` (`back`/`front`), `zoom` (ratio), `exposure` (EV index), `flash` (`off`/`auto`/`on`), `timer` (0/3/10), `ratio` (`4:3`/`16:9`), `grid` (`off`/`3x3`/`4x4`), `sound` (bool). Absent = unchanged |
| `focus` | `x`, `y` — 0..1 of the upright frame |
| `save` | `onCamera` (bool), `onRemote` (bool) |

### Camera → Remote
| `t` | Fields |
|-----|--------|
| `state` | `camera`: full settings + capabilities (`zoomMin/Max`, `exposureMin/Max/Step`, `hasFlash`, `hasFront`), `countdown` (s left on self-timer), `focusX/Y` (ring position), `paused` (camera app in the background: call, other app). Sent on connect and on every change; the remote renders its UI from it |
| `capture.done` | `id` (0 = local shutter), `name` — photo saved on Camera |
| `stream` | `level` (0 = lowest), `levels`, `width`, `height` (current preview frame), `fps` (delivered), `rttMs` (frame sent → ack). About once a second |
| `media.begin` | `transferId`, `kind` (`photo`/`video`), `mime`, `size`, `name`, `id` |
| `media.end` | `transferId`, `sha256` |
| `error` | `id`, `code`, `message` |

Remote sends `media.received` {`transferId`} after verifying the hash.

## 6. Feature parity checklist (all free)

Pairing (NSD, QR, hotspot) · cross-platform · live preview · remote shutter · timer · burst · video ·
zoom · tap focus/lock · flash/torch · exposure · night mode · lens switch · silent capture ·
voice trigger ("cheese", runs on Remote, sends `capture.photo`) · save on both · custom logo overlay
(applied on Camera before save) · grid · no watermark, no ads, no paywall.

## 7. Versioning

Major `v` mismatch → `reject: version`. Unknown JSON fields and unknown CONTROL `t` values must be ignored
(forward compatible). New frame types require a major bump.
