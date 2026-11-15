# Farsnap — TODO

Feature parity with SayCheese (incl. every Pro feature) + a few extras from alternatives.
No ads, no paywall, no watermark, no account, no internet. Watch apps out of scope.

Legend: `[ ]` todo · `[~]` in progress · `[x]` done · *(alt)* = from alternatives, not SayCheese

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
- [ ] Android ↔ Android: Wi-Fi Direct discovery + auto connect, no code needed
- [ ] Same Wi-Fi fallback: NSD `_farsnap._tcp`
- [ ] Mixed pairing: Android hosts network, shows QR (ssid/pass/host/port/code)
- [ ] QR scanner (join from QR)
- [ ] Remembered devices (skip code next time)
- [ ] Auto-reconnect after drop, phone call, or app backgrounded
- [ ] Keep link alive in background (foreground service) while recording
- [ ] Connection quality indicator (latency, fps)

## 2. Live preview
- [x] Camera: CameraX preview + frame encoder (JPEG, back-pressure via `preview.ack`)
- [x] Remote: full-screen live viewfinder, correct rotation
- [ ] Adaptive quality (drop resolution/quality on weak link)
- [ ] Live preview while recording video
- [ ] Choppy preview hint (mixed pairs: turn off Android Wi-Fi client)

## 3. Capture
- [x] Remote shutter → photo
- [ ] Self-timer (3 / 5 / 10 s) with countdown on both screens
- [ ] Burst *(alt)*
- [ ] Interval / time-lapse photos *(alt)*
- [ ] Silent mode (no shutter sound where the OS allows it)
- [ ] Full-resolution HD photos
- [ ] Shooting modes: Photo / Video / Night

## 4. Camera controls (remote-driven)
- [ ] Zoom (pinch + slider, ultra-wide 0.5x where available)
- [ ] Tap to focus + focus/exposure lock
- [ ] Exposure / brightness compensation
- [ ] Flash: off / on / auto / torch
- [ ] Night mode (CameraX Extensions)
- [ ] Front / back camera switch
- [ ] Aspect ratios (4:3, 16:9, 1:1, full)
- [ ] Grid overlay + level *(alt)*
- [ ] Mirror front camera toggle *(alt)*

## 5. Video
- [ ] Remote start / stop recording, timer on both screens
- [ ] Resolution up to 4K + fps (30 / 60) where supported
- [ ] Audio recorded on camera phone

## 6. Media
- [ ] Transfer captures to remote (chunked, sha256 verified, full quality)
- [ ] Save on both phones (toggle per side)
- [~] Save to gallery (MediaStore, `Pictures/Farsnap`, `Movies/Farsnap`)
- [ ] In-app gallery of the session's shots + share sheet
- [ ] Transfer progress for videos

## 7. Hands-free
- [ ] Voice trigger: say "cheese" (offline, on-device speech recognition)
- [ ] Voice mode on a single phone (smart self-timer, no second device)
- [ ] Custom trigger word *(alt)*

## 8. Branding
- [ ] Custom logo overlay: pick image, crop, position, size, opacity
- [ ] Applied to every shot (photos; video later)
- [ ] Never any Farsnap watermark

## 9. Session
- [ ] Swap camera/remote roles mid-session, no re-pairing
- [ ] Camera phone screen dim / keep awake while acting as camera
- [ ] Camera-side status: battery, free storage shown on remote
- [ ] Use cases surfaced on home (group photo, photo booth, baby/pet monitor)

## 10. Polish
- [ ] Onboarding + permission rationale screens
- [ ] Adaptive launcher icon + themed icon
- [ ] Tablet / foldable layouts
- [ ] Localization
- [ ] Release build, signing, F-Droid / Play listing

## 11. iOS (later)
- [ ] SwiftUI app implementing `docs/PROTOCOL.md`
- [ ] iOS ↔ iOS via Network.framework peer-to-peer (Bonjour + `includePeerToPeer`)
- [ ] Join Android network via QR (`NEHotspotConfiguration`)
