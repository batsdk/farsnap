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
   - Android host: `WifiManager.startLocalOnlyHotspot()` (auto SSID/passphrase).
   - iOS cannot create a hotspot programmatically. If iOS is involved, the **Android side always hosts**, whatever its role. iOS ↔ iOS falls back to Personal Hotspot (manual) or same Wi-Fi.
   - Joining: Android `WifiNetworkSpecifier` (API 29+) / `WifiManager` legacy; iOS `NEHotspotConfiguration`.

## 3. QR / pairing URI

The device showing the QR is the hotspot host (path 2) or the Camera (path 1).

```
farsnap://pair?v=1&role=camera&host=192.168.49.1&port=47820&code=482913&ssid=AndroidShare_1234&pass=abcd1234&sec=wpa2
```

| Param | Required | Meaning |
|-------|----------|---------|
| `v` | yes | Protocol major version |
| `role` | yes | Role of the device showing the QR |
| `host`, `port` | when showing device is Camera | TCP endpoint |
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

Preview v1 = JPEG frames (simple, decodes everywhere). Remote acks frames (`preview.ack`) and Camera
keeps at most 2 unacked frames in flight → natural back-pressure on slow links. v2 may add H.264.

## 5. Control messages

JSON, every message has `"t"` (type). Requests may carry `"id"` (int); replies echo it.

### Handshake (first frames, must complete before anything else)
```json
→ {"t":"hello","v":1,"role":"remote","name":"Pixel 9","id":"<uuid>","platform":"android","code":"482913"}
← {"t":"welcome","v":1,"name":"iPhone 16","id":"<uuid>","platform":"ios","caps":{...}}
← {"t":"reject","reason":"bad_code"|"version"|"busy"}
```
Previously paired devices (stored `id`) skip the code on the same network.

### Capabilities (`caps`, sent in `welcome` and on camera switch)
```json
{"lenses":["back","front"],"lens":"back","zoom":{"min":0.5,"max":10},"exposure":{"min":-2,"max":2,"step":0.33},
 "flash":["off","on","auto","torch"],"night":true,"video":{"res":["720p","1080p","4k"],"fps":[30,60]}}
```

### Remote → Camera
| `t` | Fields |
|-----|--------|
| `preview.ack` | `seq` |
| `capture.photo` | `id`, `timer` (s, 0–10), `burst` (count, default 1) |
| `video.start` / `video.stop` | `id` |
| `set` | any of: `lens`, `zoom`, `exposure`, `flash`, `night`, `silent`, `res`, `fps`, `grid`, `mirror` |
| `focus` | `x`, `y` (normalized 0..1 of preview), `lock` (bool) |
| `save` | `onCamera` (bool), `onRemote` (bool) |

### Camera → Remote
| `t` | Fields |
|-----|--------|
| `state` | full current settings + `recording`, `battery`, `storageFreeMb` |
| `countdown` | `remaining` |
| `capture.done` | `id` (0 = local shutter), `name` — photo saved on Camera |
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
