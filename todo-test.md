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
- [x] QR pairing between two real phones — Pixel 4 XL remote → Flip 5 camera on different home Wi-Fi networks, Wi-Fi Direct join prompt → Connected (fixed a crash: missing CHANGE_NETWORK_STATE)
- [ ] System camera app scanning the QR opens Farsnap and connects
- [x] Wrong / expired code is rejected
- [x] Remembered camera: "Or reconnect" chip connects with no QR
- [x] Forget (✕ on the chip) removes it; reconnect then needs the QR
- [x] Camera app killed + restarted (new code) → remote shows "Reconnecting…", back within ~5 s
- [x] Camera phone sent home → remote shows "Camera phone is paused"; resumes on return
- [x] Remote hidden → camera stops streaming; resumes when the remote is visible again
- [ ] Remote phone in a real phone call → reconnects / resumes afterwards
- [ ] Out of range → "Reconnecting…", then "Lost the connection" after ~1 min (seen with the camera app dead, not by walking away)

## Preview stream

- [x] Camera phone, remote and saved photo all show the same framing (16:9 and 4:3)
- [x] Adaptive quality steps down on a slow link (`make relay`, `make pair PORT=47821`, `make slow`) and back up when fast
- [x] Quality dot + resolution in the status pill (green / amber / red)

## Camera basics (try every item from the remote too)

- [x] Zoom pills + pinch zoom
- [x] Tap to focus shows the ring + brightness slider; dragging the slider changes brightness
- [x] Flash off / auto / on
- [x] Self-timer 3 s / 10 s: countdown on both phones; shutter during the countdown cancels it (3 s tested)
- [x] Ratio 16:9 (default) / 4:3
- [x] Grid 3×3 / 4×4
- [ ] Shutter sound off → silent capture (except where the law requires it)
- [x] Front / back camera switch

## Results log
- 2026-11-16, Flip 5 camera + Pixel 4 XL remote over Wi-Fi Direct (phones on different home networks). Found and fixed:
  remote crashed joining the camera's Wi-Fi (missing `CHANGE_NETWORK_STATE`); camera crashed with zero-shutter-lag
  burst (dropped ZSL) and when leaving Portrait (analysis re-enabled before the selector left the extension);
  zoom reset to 1× on Photo ↔ Portrait. Pixel 4 XL as camera: no Night/Portrait/HDR exposed, video preview 28.6 fps.
  Note: rapid Portrait/Video switching made the Flip's camera HAL log a slow flush (debuggerd dump, no crash).
- Probe now refuses `--burst`/`--interval` values the camera would ignore (it used to silently test the default).
- 2026-11-16, Flip 5 + emulator: automated probe checks — pause ✅, video + live preview ✅ (24.8 fps while recording),
  burst 10/10 ✅ but ~0.8 s per shot, interval 30/30 ✅. Devices disconnected before the on-screen checks.

## New in this round

### Mirror front camera
- [x] Settings panel shows "Mirror front camera" only on the front camera
- [x] Mirror On: saved selfie matches the viewfinder (text appears reversed, like a mirror) — EXIF orientation 7
- [x] Mirror Off: saved selfie is un-mirrored (text reads correctly) — EXIF orientation 8
- [x] Remote view flips when the setting changes, matching what will be saved

### Pro controls (Camera2 interop)
- [x] Pro button (sliders icon) in the top bar — Flip 5 back camera: manual sensor, ISO 50–3200, shutter to 1/10 s, focus ∞–10 cm, 5 WB presets
- [x] Hidden in Night / Portrait / HDR (extensions don't take manual settings) — Portrait on the Flip 5
- [x] Exposure Manual: ISO slider visibly brightens/darkens the preview; label shows "ISO n" (label no longer wraps)
- [x] Shutter slider: dark → bright; Flip 5 range is 1/52176 … ~1/10, so no "0.5s" there
- [x] Brightness slider is hidden while exposure is manual
- [x] White balance presets change the colour (Daylight, Cloudy, Tungsten, Fluorescent)
- [x] Focus Manual: slider moves focus from ∞ to close; tap-to-focus switches back to Auto
- [x] Saved photo reflects manual ISO / shutter / WB (EXIF: ISO 3068, 1/30, WB manual)
- [x] Settings survive switching to Portrait and back to Photo (no Night on the Flip 5)
- [x] All of the above from the remote

### Night mode + Portrait (CameraX Extensions)
- [x] Mode strip lists Night / Portrait only if the phone supports them — Flip 5: Portrait yes, Night not exposed to apps (hidden)
- [ ] Night: capture shows "Hold still…" and a ring on the shutter; photo is brighter and cleaner than Photo mode
- [ ] Portrait: background blur on the saved photo (needs a person / close subject)
- [x] Remote keeps a live preview in Portrait (Flip 5; viewfinder-copy fallback)
- [ ] Switching lens drops modes the front camera lacks, back to Photo

### Photo resolution + HDR
- [x] Sizes reported for the current ratio — Flip 5 16:9: 9.0 · 8.3 · 2.1 · 0.9 MP (panel itself not yet eyeballed)
- [x] Choosing a smaller size → saved photo has that size — 2.1 MP → 1920×1080
- [x] 50 MP offered only if exposed — Flip 5 doesn't expose it, not offered
- [x] Changing ratio resets the size to the largest of the new ratio — 4:3 → 12 MP
- [x] HDR row hidden where unsupported — Flip 5 doesn't expose the HDR extension · [ ] HDR on a phone that has it

### Mode strip
- [x] Strip under the viewfinder: Photo · Video · Portrait on the Flip 5; selected mode highlighted
- [x] Mode switch keeps zoom (fixed: Photo ↔ Portrait reset it to 1×)
- [x] Video shown; Time-lapse (video) not yet

### Burst
- [x] Settings → Drive: Single · Burst · Interval (Burst only in Photo mode)
- [x] Burst 10: one press → 10 photos (old pipeline: 8.1 s, ~0.8 s/shot) · [x] pill + stop square seen on screen (both phones)
- [x] Faster burst: `--burst 10` → 2.1 shots/s on the Flip 5, 1.9 on the Pixel 4 XL (target 3+ not reached; zero-shutter-lag crashed the Flip 5 and was dropped)
- [x] Burst photos upright in the gallery (EXIF orientation 6) · [ ] front camera + Mirror On saved mirrored, Off not
- [x] Photos land in `Pictures/Farsnap/Burst_<date>/` (10 files)
- [x] Pressing stop mid-burst stops it; already-captured shots are kept (12 of 20)
- [x] From the remote: same, with no "Saved" message per photo (just the flash)
- [x] Switching to Portrait with Drive = Burst shoots singles (and the Drive row hides Burst)
- [x] Self-timer + burst: countdown first, then the burst
- [x] Automated: `scripts/link_probe.py 127.0.0.1 47820 CODE --frames 5 --burst 10` → "burst: 10/10 saved"

### Interval / time-lapse photos
- [x] Drive = Interval, Every 5s: pill "Interval n · next in Xs" (∞ shots tested)
- [x] Shots are evenly spaced (5 s apart exactly) · [ ] a slow Night shot doesn't push the schedule
- [x] Shots = ∞ keeps going until stop is pressed
- [x] A run keeps going on the camera when the remote disconnects (it's the camera's job)
- [x] Photos land in `Pictures/Farsnap/Interval_<date>/` — 30/30 shots, ~1 every 2 s
- [x] Drive settings are locked (hidden) while a run is going
- [x] Camera app backgrounded mid-run: shots are skipped (known limit until the foreground service); run continues on return
- [x] Automated: `scripts/link_probe.py 127.0.0.1 47820 CODE --frames 5 --interval 2:10` → "interval: 10/10 saved"

### Video + live preview while recording
- [x] Camera phone asks for the microphone along with the camera
- [x] Mode strip → Video: viewfinder switches to 16:9, shutter becomes a red record dot
- [x] Record: "REC 0:00" pill counting on both phones, shutter turns into a stop square (started from the remote)
- [x] **Remote keeps a live, moving preview the whole time it's recording** — 24.8 fps while recording (probe)
- [x] Record started and stopped from the remote (probe + emulator)
- [x] Self-timer → countdown, then recording starts
- [x] Video lands in `Movies/Farsnap/` (14 MB for ~6 s) · [x] has an AAC stereo track; without mic permission no audio track
- [x] Mode strip and lens switch are hidden while recording; zoom still works mid-recording
- [x] Torch button (video only) turns the light on/off; leaving Video turns it off
- [ ] Pro controls work in Video (manual exposure / WB / focus visible in the recording)
- [x] Remote: "Saved on the camera phone" after stopping, no white photo flash
- [x] Camera app backgrounded mid-recording: recording stops, the part so far is saved (known limit until the foreground service)
- [ ] Record start/stop sounds follow the shutter-sound setting
- [x] Settings → Video size / Frame rate (Video mode only, hidden while recording); only sizes/rates the lens supports
- [x] Each size/fps records as labelled — `link_probe.py … --video 4 --video-quality 1080p --video-fps 60`:
  Pixel 4 XL 1080p60 → 1920×1080 59.4 fps, 720p60 → 59.9 fps; Flip 5 1080p/720p at 30 (60 not offered)
- [x] Lens switch in Video at 60 fps: no crash, options follow the lens
- [ ] 4K on a phone that can run it next to the live preview (neither test phone can)

### Onboarding + permission rationale
Reset: `adb shell run-as app.farsnap rm shared_prefs/app.xml shared_prefs/permissions.xml` + `adb shell pm revoke app.farsnap android.permission.CAMERA` (keeps remembered devices).
- [x] First launch shows the 3-page intro (Skip / Next / Get started); later launches go straight home — Pixel 4 XL
- [ ] Pairing link / `make camera` on a fresh install skips the intro
- [x] Be the camera: rationale lists Camera, Microphone (optional), Nearby devices (optional) → Continue → system prompts — Pixel 4 XL (Android 13+ wording)
- [ ] Android 12 or lower shows Location instead of Nearby devices
- [x] All denied: camera screen opens with "Allow camera"; QR still shown
- [x] Denied twice: rationale says camera access was turned off, button is "Open settings"; granting there and coming back shows the live preview
- [x] Go back from the rationale returns home without prompting
- [ ] Optional permissions asked once only: with camera allowed, re-entering skips the rationale
- [x] Be the remote: one-item rationale (no "Optional" tag) → allow → QR scanner; "Or reconnect" chips unaffected
- [ ] Remote "Not now": scanner hidden, "Allow camera to scan" button; reconnect chips still work
- [ ] Rotation on the rationale keeps state (no double prompt)

### Swap roles (no re-pairing)
Needs two real phones paired over Wi-Fi Direct (the emulator's `adb forward` link can't connect back).
- [ ] Swap button (⇄, next to Back) shows on both phones only while connected; hidden while recording or during a burst/interval run
- [ ] Tap Swap on the remote: it becomes the camera ("Waiting for …", no QR sheet); the old camera becomes the remote ("Switching roles…") and shows the live view within a few seconds
- [ ] Tap Swap on the camera: same result (it asks the remote, which drives the swap)
- [ ] No Wi-Fi "Connect to device" prompt during the swap (the group stays up)
- [ ] Swap back again: works, still no QR
- [ ] After a swap, Back on either phone goes home (not to the old role's screen)
- [ ] New camera's permissions not yet granted: rationale shows, the other phone keeps waiting, connects once allowed
- [ ] Other phone never starts its camera (e.g. Go back on the rationale): remote shows "… didn't start its camera" after ~1 min
- [ ] Remembered cameras after a swap: "Or reconnect" chip for the original camera still works later (Wi-Fi details kept)
- [ ] Old camera's settings (zoom, timer…) don't carry over: the new camera starts fresh (expected)

### Camera phone screen dim / keep awake
- [ ] Camera screen never sleeps while open (paired or not)
- [ ] Paired, no touches for 30 s: screen goes to minimum brightness with a dark veil, "Tap to wake"
- [ ] A tap wakes it and doesn't press anything underneath
- [ ] Remote-triggered self-timer wakes the camera screen for the countdown, dims again 30 s later
- [ ] Settings → Camera phone screen → Stay bright (from either phone): never dims; Dim when idle brings it back
- [ ] Not paired (QR showing) or remote dropped: never dims
- [ ] Leaving the camera screen restores the normal brightness

### Camera phone status on the remote
- [ ] Remote shows a pill under the link status: battery icon + % and storage icon + free space (e.g. "82%  41 GB free")
- [ ] Plugging in the camera phone switches to the charging icon within a few seconds
- [ ] Battery ≤ 15 % and not charging: amber with the alert icon
- [ ] Free space < 1 GB: amber (fill the phone or fake it with a big file)
- [ ] Free space updates after shooting a video (within ~30 s)
- [ ] Hidden while reconnecting

### Use cases on home
- [ ] "Made for" row between the role tiles and "How it works": Group photos, Photo booth, Baby or pet monitor
- [ ] Scrolls sideways, cards share one height, readable in light and dark theme

### Transfer to remote + Save on
Probe: `scripts/link_probe.py 127.0.0.1 47820 CODE --frames 5 --transfer` (photo) or `… --transfer --video 5` (video):
prints size, MB/s and "sha256 ok". Other probe checks now turn Save on remote off first.
- [ ] Automated: `--transfer` → photo arrives, sha256 ok
- [ ] Automated: `--transfer --video 5` → video arrives, sha256 ok; note MB/s over USB and over Wi-Fi Direct
- [ ] Settings → Save on: Both / Camera / Remote, same on both phones; Both by default
- [ ] Both: photo from the remote → "Saved on both phones"; it's in the remote's gallery under Pictures/Farsnap, same size and EXIF as the camera's
- [ ] Remote's copy opens upright (EXIF orientation kept); front camera + mirror matches the camera's copy
- [ ] Camera only: no transfer, remote says "Saved on the camera phone"
- [ ] Remote only: photo lands on the remote, then disappears from the camera's gallery; camera's last-photo button goes away
- [ ] Remote only with no remote connected: camera keeps every shot
- [ ] Video: "Receiving video n%" pill counts up on the remote; lands in Movies/Farsnap and plays
- [ ] Preview stays usable while a long video transfers (expect lower quality for a moment)
- [ ] Burst 10 with Both: all 10 arrive in `Pictures/Farsnap/Burst_<date>/` on the remote, no snackbar per photo
- [ ] Interval run: shots arrive as they're taken, into the run's folder
- [ ] Link drop mid-video-transfer (walk away / kill Wi-Fi): no half file in the remote's gallery; after the reconnect the video arrives complete
- [ ] Remote phone almost full: "Couldn't save a copy on this phone…"; camera keeps its copy even with Remote only
- [ ] A different remote connecting doesn't get the previous remote's queued shots
- [ ] Android 9 or lower remote (no storage permission): copy fails cleanly, camera keeps the shot

### Phone ↔ phone Wi-Fi Direct (`make p2p`)
Plug in both phones (unlocked, Wi-Fi on), run `make p2p`, tap Connect on the remote's prompt. First phone = camera;
swap with `CAMERA=<serial> REMOTE=<serial> make p2p`. Prints PASS/FAIL, join time, addresses, stream stats and
whether the remote kept its internet. Paste each result line here.
- [x] Pixel 4 XL remote → Flip 5 camera, different home Wi-Fi networks (manual, 2026-11-16)
- [ ] `make p2p`: Flip 5 camera → Pixel 4 XL remote (repeat of the above, now scripted; note join time + stream fps)
- [ ] `make p2p` reversed: Pixel 4 XL camera → Flip 5 remote
- [ ] Both phones with Wi-Fi on but not on any network
- [ ] Both phones on the same home Wi-Fi (must still say "via Wi-Fi Direct", not "current network")
- [ ] Remote on mobile data only: join works, remote internet still works afterwards
- [ ] Decline the Connect prompt: remote log "join failed or declined", falls back to the current network (FAIL if none)
- [ ] Second run without reinstall (`NO_INSTALL=1 make p2p`): no new prompt or a faster one (Android remembers the approval)
- [ ] Remembered camera: back out on the remote, tap the "Or reconnect" chip → rejoins the group, no QR
- [ ] Camera app restarted mid-session → remote rejoins the group and reconnects within ~5 s
- [ ] Android 12 or lower phone as camera (Location permission path), if one is available

