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

1. **Same Wi-Fi** — Camera advertises Bonjour/NSD service `_farsnap._tcp` (TXT: `v=1`, `name=<device name>`, `id=<uuid>`) while no remote is connected. Remote browses and lists cameras.
2. **No router (QR pairing)** — one phone creates a hotspot, other joins via QR:
   - Android host: Wi-Fi Direct group (`WifiP2pManager.createGroup`), owner at `192.168.49.1`. Remotes join it as a plain WPA2 network.
   - iOS cannot create a hotspot programmatically. If iOS is involved, the **Android side always hosts**, whatever its role. iOS ↔ iOS falls back to Personal Hotspot (manual) or same Wi-Fi.
   - Joining: Android `WifiNetworkSpecifier` (API 29+) / `WifiManager` legacy; iOS `NEHotspotConfiguration`.
3. **No router, no QR (Android ↔ Android)** — while no remote is connected, the Android Camera also answers
   Wi-Fi Direct DNS-SD queries for `_farsnap._tcp` (instance = device name) with TXT
   `v`, `id`, `name`, `port`, `host` (group owner address), `ssid`, `pass`. A remote that finds it joins the
   group as in path 2. iOS can't do Wi-Fi Direct and never sees this.

Without a QR, the remote still needs the camera's 6-digit `code`: the camera shows it under its QR and
the user types it on the remote. A remote that already holds a token (§5) needs no code and connects to a
remembered camera on its own as soon as it shows up. Prefer the shared Wi-Fi when a camera is found on
both paths (no "connect to device" prompt).

Security: the Wi-Fi Direct TXT record broadcasts the group passphrase to anyone in radio range while the
camera is unpaired. Joining the group only reaches the Farsnap port, which still needs the code or a
token; the camera waits 1 s after every wrong code, so guessing all 10^6 codes takes days.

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

The preview stream keeps running while recording (ImageAnalysis alongside VideoCapture), so the remote watches live. Video is always 16:9.
Stream frames are never mirrored; the remote flips its view when `lens == front && mirror`, so it shows what will be saved.
In extension modes where the phone can't run ImageAnalysis, the camera streams copies of its own viewfinder instead (~15 fps).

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

### Role swap
Either phone can swap roles mid-session, with no QR and no re-pairing:
```json
← {"t":"swap.request"}                        (camera's user tapped Swap; the remote answers with swap)
→ {"t":"swap","code":"731904","port":47820}   (remote's user tapped Swap, or answering swap.request)
```
After sending `swap` the remote closes the link and starts listening as a camera on `port`, accepting the
one-time `code` like a QR code. The camera closes its link and server and connects, as a remote, to the
address it saw the old link on (`code` pairing, so both sides get a fresh token). The Wi-Fi Direct group
stays up through the swap: the host keeps hosting it whatever its new role, and the joined phone keeps its
network request. The new remote retries for about a minute while the other phone starts its camera.
Not offered while recording or during a burst/interval run.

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
| `capture.photo` | `id`. The shutter: uses the camera's current `timer` and `drive`. During a countdown it cancels the countdown; during a burst/interval run it stops the run. In `video` mode it starts/stops recording |
| `video.start` / `video.stop` | `id` |
| `swap` | `code`, `port`. This phone becomes the camera (see Role swap) |
| `set` | any of: `lens` (`back`/`front`), `mode` (`photo`/`video`/`night`/`portrait`), `torch` (video only), `zoom` (ratio), `exposure` (EV index), `flash` (`off`/`auto`/`on`), `timer` (0/3/10), `ratio` (`4:3`/`16:9`), `resolution` (`"WxH"` from `resolutions`), `videoQuality` (`2160p`/`1080p`/`720p` from `videoQualities`), `videoFps` (30/60 from `videoFpsOptions`; both ignored while recording), `hdr`, `mirror`, `grid` (`off`/`3x3`/`4x4`), `sound`, pro: `manualExposure`, `iso`, `shutterNs`, `wb` (`auto`/`daylight`/`cloudy`/`incandescent`/`fluorescent`/`custom`, from `wbModes`), `wbKelvin` (2000–10000, light temperature for `custom`), `wbTint` (-50 green to +50 magenta), `proPanel` (Pro panel opened/closed on that phone; Photo leaves the Auto extension while it's open or any pro setting is manual, so the session switch happens on open rather than on each toggle), `manualFocus`, `focusDistance` (diopters, 0 = ∞), `saveOnCamera` / `saveOnRemote` (where shots are kept; a change that would turn both off is ignored), `dimScreen` (camera phone dims after 30 s without a touch while a remote is connected), `drive` (`single`/`burst`/`interval`), `burstCount` (5/10/20), `intervalSec` (2/5/10/30/60), `intervalShots` (10/30/100, 0 = until stopped). Absent = unchanged; drive settings are ignored while a run is going |
| `focus` | `x`, `y` — 0..1 of the upright frame |
| `media.received` | `transferId`, `ok` (bool, default true). See Media transfer |
| `media.get` | `shot`. Send this shot at full quality for the gallery. See Gallery |

### Camera → Remote
| `t` | Fields |
|-----|--------|
| `state` | `camera`: full settings + capabilities (`zoomMin/Max`, `exposureMin/Max/Step`, `hasFlash`, `hasFront`), `countdown` (s left on self-timer), `focusX/Y` (ring position), `paused` (camera app in the background: call, other app), `capturing`, `recording` + `recordingSeconds`, `torch`, run progress (`sequenceRunning`, `sequenceTaken`, `sequenceTotal` (0 = open-ended), `nextShotIn`), supported `modes`, `resolutions`, `videoQualities` + `videoFpsOptions` (only what the lens records next to preview + analysis; 60 fps needs a fixed 60 fps camera range), `hasHdr`, and pro ranges (`manualSupported`, `isoMin/Max`, `shutterMinNs/MaxNs`, `focusMax`, `wbModes`; `custom` is listed only when the lens takes manual colour correction), `wbKelvin`, `wbTint`, camera phone health (`battery` percent, `charging`, `freeBytes` where photos are saved; -1 = unknown). Pro settings apply only in Photo mode without HDR (`proAvailable`). Sent on connect and on every change; the remote renders its UI from it |
| `swap.request` | — Camera's user asked to swap roles; the remote answers with `swap` |
| `capture.done` | `id` (0 = local shutter), `name` — photo saved on Camera |
| `stream` | `level` (0 = lowest), `levels`, `width`, `height` (current preview frame), `fps` (delivered), `rttMs` (frame sent → ack). About once a second |
| `media.begin` | `transferId`, `kind` (`photo`/`video`), `mime`, `size`, `name`, `id` (capture request; 0 = local shutter), `folder` (burst/interval album, e.g. `Burst_20261116_101500`; absent for single shots), `shot` (see Gallery; 0 = unknown), `review` (true = answer to `media.get`, not a Save-on-remote copy) |
| `media.shot` | `shot`, `name`, `kind`, `thumb` (base64 JPEG, long side ≤ 320 px; absent if none could be made). A shot was saved this session |
| `media.unavailable` | `shot`. Answer to `media.get` when the camera can't send it |
| `media.end` | `transferId`, `sha256` (lowercase hex of the whole file) |
| `error` | `id`, `code`, `message` |

### Media transfer (Save on remote)
With `saveOnRemote` on, every saved photo and video goes to the remote byte for byte (full quality, EXIF kept):
`media.begin`, then MEDIA_CHUNK frames of 128 KiB in order, then `media.end`. One file at a time; chunks
interleave with preview frames and pings on the same link. The remote writes into a hidden gallery entry
(`Pictures/Farsnap[/folder]`, `Movies/Farsnap`), checks size + sha256, publishes it and answers
`media.received` {`transferId`, `ok`}. On `ok: false` (corrupt, no space, can't write) or no answer within
60 s, the camera gives up on that file and keeps its own copy.

Shots wait in a camera-side queue until confirmed: if the link drops, half-received files are deleted on the
remote and resent from the start after the reconnect (new `transferId`). A different remote connecting
clears the queue. With `saveOnCamera` off, the camera deletes its copy only after `ok: true`; with no remote
connected, or after a failed transfer, it keeps everything.

### Gallery (review shots on the remote)
Every photo and video saved while a remote is paired is announced with `media.shot`, in capture order, so the
remote can show the session's shots in a grid. `shot` is an id the camera picks (Android: the MediaStore id),
unique on that camera phone. Shots not yet announced when the link drops are announced after the reconnect;
a different remote only hears about shots taken after it connected.

To see one at full quality the remote sends `media.get` {`shot`}. The camera sends the file like any other
transfer, with `review: true`, ahead of queued Save-on-remote copies; the remote keeps it in a private cache
(not its gallery) for viewing and sharing, and still answers `media.received`. A review transfer never deletes
the camera's copy. A shot that wasn't announced to this remote, or that's gone from the camera, is answered with
`media.unavailable`. After a reconnect the remote sends `media.get` again for fetches that hadn't finished.
Save-on-remote transfers carry `shot` too, so the remote's gallery uses that copy instead of fetching it.

## 6. Feature parity checklist (all free)

Pairing (NSD, QR, hotspot) · cross-platform · live preview · remote shutter · timer · burst · video ·
zoom · tap focus/lock · flash/torch · exposure · night mode · lens switch · silent capture ·
voice trigger ("cheese", runs on Remote, sends `capture.photo`) · save on both · custom logo overlay
(applied on Camera before save) · grid · no watermark, no ads, no paywall.

## 7. Versioning

Major `v` mismatch → `reject: version`. Unknown JSON fields and unknown CONTROL `t` values must be ignored
(forward compatible). New frame types require a major bump.
