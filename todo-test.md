# Farsnap — device test checklist

Manual tests for features that unit tests can't cover. Run with the Samsung (camera) + emulator (remote)
unless a test says otherwise. Tick `[x]` when it passes on a device; note the device and result if it fails.

Legend: `[ ]` not tested · `[x]` passed · `[!]` failed (add a note)

## Setup

```sh
make emu            # boot the emulator (cold boot if it's been running a long time: `adb emu kill` first)
make all            # build, install on Samsung + emulator, USB link (Mac:47820 → Samsung)
make camera         # Samsung straight into camera mode
make pair           # emulator remote connects to it (repeat if it lands on home)
make test           # JVM unit tests (no devices needed)
```

Handy: `make logs` (Samsung logcat), `scripts/link_probe.py` (fake remote), `make relay` + `make slow` (weak link).
A real phone as the remote gives far better fps than the emulator, which maxes out the Mac's CPU.

## Pairing and link

- [x] QR pairing: emulator connects via `make pair`; Samsung shows "Connected to …"
- [ ] QR pairing between two real phones (scan with the in-app scanner, tap Connect on the system prompt)
- [ ] System camera app scanning the QR opens Farsnap and connects
- [x] Wrong / expired code is rejected
- [x] Remembered camera: "Or reconnect" chip connects with no QR
- [ ] Forget (✕ on the chip) removes it; reconnect then needs the QR
- [x] Camera app killed + restarted (new code) → remote shows "Reconnecting…", back within ~5 s
- [x] Camera phone sent home → remote shows "Camera phone is paused"; resumes on return
- [x] Remote hidden → camera stops streaming; resumes when the remote is visible again
- [ ] Remote phone in a real phone call → reconnects / resumes afterwards
- [ ] Out of range → "Reconnecting…", then "Lost the connection" after ~1 min

## Preview stream

- [x] Camera phone, remote and saved photo all show the same framing (16:9 and 4:3)
- [x] Adaptive quality steps down on a slow link (`make relay`, `make pair PORT=47821`, `make slow`) and back up when fast
- [x] Quality dot + resolution in the status pill (green / amber / red)

## Camera basics (try every item from the remote too)

- [x] Zoom pills + pinch zoom
- [ ] Tap to focus shows the ring + brightness slider; dragging the slider changes brightness
- [x] Flash off / auto / on
- [ ] Self-timer 3 s / 10 s: countdown on both phones; shutter during the countdown cancels it
- [x] Ratio 16:9 (default) / 4:3
- [x] Grid 3×3 / 4×4
- [ ] Shutter sound off → silent capture (except where the law requires it)
- [ ] Front / back camera switch

## Results log
- 2026-11-16, Flip 5 + emulator: automated probe checks — pause ✅, video + live preview ✅ (24.8 fps while recording),
  burst 10/10 ✅ but ~0.8 s per shot, interval 30/30 ✅. Devices disconnected before the on-screen checks.

## New in this round

### Mirror front camera
- [ ] Settings panel shows "Mirror front camera" only on the front camera
- [ ] Mirror On: saved selfie matches the viewfinder (text appears reversed, like a mirror)
- [ ] Mirror Off: saved selfie is un-mirrored (text reads correctly)
- [ ] Remote view flips when the setting changes, matching what will be saved

### Pro controls (Camera2 interop)
- [x] Pro button (sliders icon) in the top bar — Flip 5 back camera: manual sensor, ISO 50–3200, shutter to 1/10 s, focus ∞–10 cm, 5 WB presets
- [ ] Hidden in Night / Portrait / HDR (extensions don't take manual settings)
- [ ] Exposure Manual: ISO slider visibly brightens/darkens the preview; label shows "ISO n"
- [ ] Shutter slider: 1/4000 dark → 1/2 s bright and blurry; label "1/n" or "0.5s"
- [ ] Brightness slider is hidden while exposure is manual
- [ ] White balance presets change the colour (Daylight, Cloudy, Tungsten, Fluorescent)
- [ ] Focus Manual: slider moves focus from ∞ to close; tap-to-focus switches back to Auto
- [ ] Saved photo reflects manual ISO / shutter / WB
- [ ] Settings survive switching to Night and back to Photo
- [ ] All of the above from the remote

### Night mode + Portrait (CameraX Extensions)
- [x] Mode strip lists Night / Portrait only if the phone supports them — Flip 5: Portrait yes, Night not exposed to apps (hidden)
- [ ] Night: capture shows "Hold still…" and a ring on the shutter; photo is brighter and cleaner than Photo mode
- [ ] Portrait: background blur on the saved photo (needs a person / close subject)
- [ ] Remote keeps a live preview in Night and Portrait (falls back to viewfinder copy if the phone can't run analysis)
- [ ] Switching lens drops modes the front camera lacks, back to Photo

### Photo resolution + HDR
- [x] Sizes reported for the current ratio — Flip 5 16:9: 9.0 · 8.3 · 2.1 · 0.9 MP (panel itself not yet eyeballed)
- [ ] Choosing a smaller size → saved photo has that size (check in Gallery → Details)
- [x] 50 MP offered only if exposed — Flip 5 doesn't expose it, not offered
- [ ] Changing ratio resets the size to the largest of the new ratio
- [x] HDR row hidden where unsupported — Flip 5 doesn't expose the HDR extension · [ ] HDR on a phone that has it

### Mode strip
- [x] Strip under the viewfinder: Photo · Video · Portrait on the Flip 5; selected mode highlighted
- [ ] Mode switch keeps zoom
- [x] Video shown; Time-lapse (video) not yet

### Burst
- [ ] Settings → Drive: Single · Burst · Interval (Burst only in Photo mode)
- [x] Burst 10: one press → 10 photos (8.1 s, ~0.8 s/shot — slow, see note) · [ ] pill + stop square seen on screen
- [x] Photos land in `Pictures/Farsnap/Burst_<date>/` (10 files)
- [ ] Pressing stop mid-burst stops it; already-captured shots are kept
- [ ] From the remote: same, with no "Saved" message per photo (just the flash)
- [ ] Switching to Night with Drive = Burst shoots singles (and the Drive row hides Burst)
- [ ] Self-timer + burst: countdown first, then the burst
- [x] Automated: `scripts/link_probe.py 127.0.0.1 47820 CODE --frames 5 --burst 10` → "burst: 10/10 saved"

### Interval / time-lapse photos
- [ ] Drive = Interval, Every 5s, Shots 10: pill "Interval n/10 · next in Xs" on both phones
- [ ] Shots are evenly spaced (check timestamps); a slow Night shot doesn't push the schedule
- [ ] Shots = ∞ keeps going until stop is pressed
- [x] A run keeps going on the camera when the remote disconnects (it's the camera's job)
- [x] Photos land in `Pictures/Farsnap/Interval_<date>/` — 30/30 shots, ~1 every 2 s
- [ ] Drive settings are locked (hidden) while a run is going
- [ ] Camera app backgrounded mid-run: shots are skipped (known limit until the foreground service); run continues on return
- [ ] Automated: `scripts/link_probe.py 127.0.0.1 47820 CODE --frames 5 --interval 2:10` → "interval: 10/10 saved"

### Video + live preview while recording
- [ ] Camera phone asks for the microphone along with the camera
- [x] Mode strip → Video: viewfinder switches to 16:9, shutter becomes a red record dot
- [ ] Record from the camera phone: "REC 0:00" pill counting on both phones, shutter turns into a stop square
- [x] **Remote keeps a live, moving preview the whole time it's recording** — 24.8 fps while recording (probe)
- [x] Record started and stopped from the remote (probe + emulator)
- [ ] Self-timer → countdown, then recording starts
- [x] Video lands in `Movies/Farsnap/` (14 MB for ~6 s) · [ ] plays with sound; without mic permission it plays silent
- [ ] Mode strip and lens switch are hidden while recording; zoom / focus / exposure still work mid-recording
- [ ] Torch button (video only) turns the light on/off; leaving Video turns it off
- [ ] Pro controls work in Video (manual exposure / WB / focus visible in the recording)
- [x] Remote: "Saved on the camera phone" after stopping, no white photo flash
- [ ] Camera app backgrounded mid-recording: recording stops, the part so far is saved (known limit until the foreground service)
- [ ] Record start/stop sounds follow the shutter-sound setting
