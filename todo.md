# Farsnap — TODO

Feature parity with SayCheese (incl. every Pro feature) + a few extras from alternatives.
No ads, no paywall, no watermark, no account, no internet. Watch apps out of scope.

Legend: `[ ]` todo · `[~]` in progress / built but untested · `[x]` done · *(alt)* = from alternatives, not SayCheese
Device test checklist: [`todo-test.md`](todo-test.md).

## 0. Dev setup
- [x] Android project (Kotlin, Compose, Material 3, CameraX)
- [x] Wire protocol spec — `docs/PROTOCOL.md`
- [x] CLI workflow for VSCodium (`scripts/dev.sh`, `.vscode/` tasks)
- [x] Emulator ↔ phone test link over USB (`adb forward`, no network needed)

## 1. Link (the hard part)
How SayCheese does it: Wi-Fi Direct on Android, Apple peer-to-peer on iPhone, and for mixed pairs the
Android phone hosts its own network + QR code that the iPhone scans and joins. Bluetooth alone is too slow for live preview.
- [x] Framed TCP transport + handshake (`hello` / `welcome`, pairing code)
- [x] Dev link: connect by address (emulator ↔ phone via `adb forward`)
- [x] Android ↔ Android: Wi-Fi Direct discovery (DNS-SD TXT carries the group credentials while unpaired), "Nearby" list on the remote + 6-digit code from the camera screen; remembered cameras connect on their own (tested Flip 5 ↔ Pixel 4 XL, 2026-11-17)
- [~] Same Wi-Fi fallback: NSD `_farsnap._tcp`, same "Nearby" list, no join prompt — camera advertises (seen in logs); remote side untested (no shared Wi-Fi yet)
- [x] Wrong code throttle: camera waits 1 s after each rejected code
- [x] QR pairing: camera hosts Wi-Fi Direct group, shows QR (ssid/pass/hosts/port/code)
- [x] QR scanner (ML Kit, offline) + join Wi-Fi Direct via system prompt
- [x] `farsnap://pair` deep link (system camera opens app; `make pair` for emulator)
- [~] Verify phone ↔ phone Wi-Fi Direct join on two real devices — Pixel 4 XL remote → Flip 5 camera passes (`make p2p`, 2026-11-17); reversed fails when the Pixel's group is on 5 GHz (see todo-test.md)
- [x] Remembered devices: token from QR pairing, HMAC challenge later; "Or reconnect" chips on the remote
- [ ] Camera-side list of trusted remotes (view / revoke)
- [x] Auto-reconnect after drop, phone call, or app backgrounded (2 s ping / 6 s watchdog, ~1 min of retries)
- [x] Pause stream while remote app is hidden; "camera paused" overlay while camera app is hidden
- [ ] Keep link alive in background (foreground service) while recording
- [x] Connection quality indicator (green/amber/red dot + stream resolution, both phones)

## 2. Live preview
- [x] Camera: CameraX preview + frame encoder (JPEG, back-pressure via `preview.ack`)
- [x] Remote: full-screen live viewfinder, correct rotation
- [x] Adaptive quality (RTT-driven ladder 180p–720p, steps down fast, up after 3 good seconds)
- [x] Live preview while recording video (tested: 24.8 fps while recording on the Flip 5)
- [ ] Choppy preview hint (mixed pairs: turn off Android Wi-Fi client)

## 3. Capture
- [x] Remote shutter → photo
- [x] Self-timer (3 / 10 s) with countdown on both screens
- [x] Burst *(alt)*: 5 / 10 / 20, back-to-back captures, own folder (tested: 10/10)
- [x] Faster burst: in-memory capture + background saving — 2.1 shots/s on the Flip 5 (was 1.2), 1.9 on the Pixel 4 XL. Zero-shutter-lag dropped: it can't bind next to preview + analysis on the Flip 5 (crash)
- [x] Interval / time-lapse photos *(alt)*: every 2 s – 1 min, 10 / 30 / 100 / ∞ shots (tested: 30/30)
- [ ] Assemble an interval run into a time-lapse video (with video recording)
- [x] Silent mode (no shutter sound where the OS allows it)
- [x] Full-resolution HD photos
- [~] Shooting modes: Photo / Video / Night / Portrait

## 4. Camera controls (remote-driven)
Pixel-camera style UI, identical on both phones (camera phone = source of truth, `state` / `set`).
- [x] Same framing on camera, remote and saved photo (WYSIWYG)
- [x] Zoom (pinch + slider, ultra-wide 0.5x where available)
- [x] Tap to focus (+ brightness slider) · [ ] focus/exposure lock
- [x] Exposure / brightness compensation
- [x] Flash: off / auto / on · [~] torch (video) — built, needs device test
- [~] Night mode (CameraX Extensions) — built, needs device test
- [x] Front / back camera switch
- [x] Aspect ratios 4:3, 16:9 · [ ] 1:1, full
- [x] Grid overlay 3×3 / 4×4 · [ ] level *(alt)*
- [~] Mirror front camera toggle *(alt)* — built, needs device test
- [~] Pro controls: ISO, shutter speed, white balance, manual focus (Camera2 interop) — built, needs device test
- [~] Night mode + Portrait (CameraX Extensions, where the phone supports them) — built, needs device test
- [~] Photo resolution picker (e.g. 12 MP / 50 MP) + HDR toggle — built, needs device test
- [~] Mode strip: Photo · Video · Night · Portrait built · Time-lapse video next

## 5. Video
- [x] Remote start / stop recording, REC timer on both screens
- [x] Video size (4K / 1080p / 720p) + frame rate (30 / 60) where supported. Only combos that bind next to preview + analysis are offered: Pixel 4 XL 1080p/720p at 30 or 60, Flip 5 1080p/720p at 30 (neither runs 4K with the live preview)
- [~] Audio recorded on camera phone (mic permission; silent without it) — built, needs device test

## 6. Media
- [x] Transfer captures to remote (128 KiB MEDIA_CHUNKs, sha256 verified, full quality, queued + resent after a drop)
- [x] Save on: Both / Camera / Remote (settings, both phones; never "nowhere"; camera copy deleted only after a verified transfer)
- [~] Save to gallery (MediaStore, `Pictures/Farsnap`, `Movies/Farsnap`)
- [ ] In-app gallery of the session's shots + share sheet
- [x] Transfer progress for videos ("Receiving video 45%" pill on the remote; photos too)

## 7. Hands-free
- [ ] Voice trigger: say "cheese" (offline, on-device speech recognition)
- [ ] Voice mode on a single phone (smart self-timer, no second device)
- [ ] Custom trigger word *(alt)*

## 8. Branding
- [ ] Custom logo overlay: pick image, crop, position, size, opacity
- [ ] Applied to every shot (photos; video later)
- [ ] Never any Farsnap watermark

## 9. Session
- [x] Swap camera/remote roles mid-session, no re-pairing (`swap` / `swap.request`, Wi-Fi Direct group kept up). Not over the `adb forward` dev link
- [x] Camera phone screen: kept awake (also after a role swap); dims after 30 s idle while a remote is connected, tap to wake, stays bright during a countdown; "Camera phone screen" setting (both phones)
- [x] Camera-side status: battery, charging, free storage pill on the remote, amber when ≤ 15 % (< 1 GB not tested)
- [~] Use cases surfaced on home (group photo, photo booth, baby/pet monitor) — built, needs device test

## 10. Polish
- [x] Material 3 Expressive redesign (home, camera, remote)
- [x] Onboarding (3-page intro, first launch only) + permission rationale before each role's system prompt, Settings path when denied for good
- [ ] Adaptive launcher icon + themed icon
- [ ] Tablet / foldable layouts
- [ ] Localization
- [ ] Release build, signing, F-Droid / Play listing

## 11. iOS (later)
- [ ] SwiftUI app implementing `docs/PROTOCOL.md`
- [ ] iOS ↔ iOS via Network.framework peer-to-peer (Bonjour + `includePeerToPeer`)
- [ ] Join Android network via QR (`NEHotspotConfiguration`)
