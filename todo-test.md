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
- 2026-11-17, Flip 5 + Pixel 4 XL over Wi-Fi Direct (different home networks; the Pixel's had no internet). Found and
  fixed: screen not kept on after a role swap (keep-on/system-bar overlap between screens); Nearby got no TXT record
  (PTR-only query); Forget didn't relist a nearby camera; Disconnect auto-connected straight back; camera restart tore
  down a live group (30 s rejoin); a leftover own group on the remote clashed at 192.168.49.1; Nearby discovery made
  the Flip's join scan fail ("device busy"); `p2p_check.sh` read a stale pairing link. Open: Flip remote can't join
  the Pixel's 5 GHz group. Not testable here: same-Wi-Fi/NSD (no shared network), Night/HDR/4K, Android ≤ 12,
  phone call, walking out of range, sounds.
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
- [x] Pro chip ("Pro", next to the zoom pills; was a sliders icon in the top bar until 2026-11-17) — Flip 5 back camera: manual sensor, ISO 50–3200, shutter to 1/10 s, focus ∞–10 cm, 5 WB presets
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
- [ ] Switching lens drops modes the front camera lacks, back to Photo (n/a on these phones: the Flip's front has Portrait too, the Pixel has no extensions)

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
- [x] Burst photos upright in the gallery (EXIF orientation 6) · [x] front camera + Mirror On saved mirrored, Off not (EXIF 7 / 8)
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
- [x] Pairing link / `make camera` on a fresh install skips the intro (plain launch shows it)
- [x] Be the camera: rationale lists Camera, Microphone (optional), Nearby devices (optional) → Continue → system prompts — Pixel 4 XL (Android 13+ wording)
- [ ] Android 12 or lower shows Location instead of Nearby devices
- [x] All denied: camera screen opens with "Allow camera"; QR still shown
- [x] Denied twice: rationale says camera access was turned off, button is "Open settings"; granting there and coming back shows the live preview
- [x] Go back from the rationale returns home without prompting
- [x] Optional permissions asked once only: with camera allowed, re-entering skips the rationale (remote, Nearby denied)
- [x] Be the remote: one-item rationale (no "Optional" tag) → allow → QR scanner; "Or reconnect" chips unaffected
  (now two optional items: Camera + Nearby devices, see Nearby below)
- [x] Remote "Not now": scanner hidden, "Allow camera to scan" button; reconnect chips still work
- [x] Rotation on the rationale keeps state (no double prompt)

### Swap roles (no re-pairing)
Needs two real phones paired over Wi-Fi Direct (the emulator's `adb forward` link can't connect back).
- [x] Swap button (⇄, next to Back) shows on both phones only while connected; hidden while recording or during a burst/interval run (recording checked)
- [x] Tap Swap on the remote: it becomes the camera ("Waiting for …", no QR sheet); the old camera becomes the remote ("Switching roles…") and shows the live view within a few seconds (8 s)
- [x] Tap Swap on the camera: same result (it asks the remote, which drives the swap) (4 s)
- [x] No Wi-Fi "Connect to device" prompt during the swap (the group stays up)
- [x] Swap back again: works, still no QR
- [x] After a swap, Back on either phone goes home (not to the old role's screen)
- [x] New camera's permissions not yet granted: rationale shows, the other phone keeps waiting, connects once allowed (6 s)
- [x] Other phone never starts its camera (e.g. Go back on the rationale): remote shows "… didn't start its camera" after ~1 min (92 s)
- [x] Remembered cameras after a swap: "Or reconnect" chip for the original camera still works later (Wi-Fi details kept)
- [x] Screen stays on after a swap (fixed: the leaving screen cleared keep-screen-on; the Flip slept at its 2-min timeout). Both phones keep FLAG_KEEP_SCREEN_ON after two swaps
- [ ] Old camera's settings (zoom, timer…) don't carry over: the new camera starts fresh (expected)

### Camera phone screen dim / keep awake
- [x] Camera screen never sleeps while open (paired or not) — after the swap fix above
- [x] Paired, no touches for 30 s: screen goes to minimum brightness with a dark veil, "Tap to wake" (window brightness 0.01). Twice early on it hadn't dimmed at 35 s; not reproduced in 5 later tries
- [x] A tap wakes it and doesn't press anything underneath (tap on the shutter: no photo)
- [x] Remote-triggered self-timer wakes the camera screen for the countdown · [ ] dims again 30 s later (cut short by the sleep bug)
- [x] Settings → Camera phone screen → Stay bright (from either phone): never dims; Dim when idle brings it back
- [x] Not paired (QR showing) or remote dropped: never dims (QR showing checked)
- [x] Leaving the camera screen restores the normal brightness

### Camera phone status on the remote
- [x] Remote shows a pill under the link status: battery icon + % and storage icon + free space (e.g. "82%  41 GB free")
- [x] Plugging in the camera phone switches to the charging icon within a few seconds (faked with `dumpsys battery`; charging is read from the battery status, not the plug)
- [x] Battery ≤ 15 % and not charging: amber with the alert icon
- [ ] Free space < 1 GB: amber (fill the phone or fake it with a big file)
- [ ] Free space updates after shooting a video (within ~30 s)
- [ ] Hidden while reconnecting

### Use cases on home
- [ ] "Made for" row between the role tiles and "How it works": Group photos, Photo booth, Baby or pet monitor
- [ ] Scrolls sideways, cards share one height, readable in light and dark theme

### Transfer to remote + Save on
Probe: `scripts/link_probe.py 127.0.0.1 47820 CODE --frames 5 --transfer` (photo) or `… --transfer --video 5` (video):
prints size, MB/s and "sha256 ok". Other probe checks now turn Save on remote off first.
- [x] Automated: `--transfer` → photo arrives, sha256 ok (Flip 5, 478 KB, USB)
- [x] Automated: `--transfer --video 5` → video arrives, sha256 ok; note MB/s over USB and over Wi-Fi Direct (5.1 MB over USB; over Wi-Fi Direct a 40 MB video took ~3 s)
- [x] Settings → Save on: Both / Camera / Remote, same on both phones; Camera by default (was Both until 2026-11-17)
- [x] Both: photo from the remote → "Saved on both phones"; it's in the remote's gallery under Pictures/Farsnap, same size and EXIF as the camera's (byte-identical, sha256)
- [x] Remote's copy opens upright (EXIF orientation kept); front camera + mirror matches the camera's copy (byte-identical)
- [x] Camera only: no transfer, remote says "Saved on the camera phone"
- [x] Remote only: photo lands on the remote, then disappears from the camera's gallery; camera's last-photo button goes away
- [x] Remote only with no remote connected: camera keeps every shot
- [x] Video: "Receiving video n%" pill counts up on the remote; lands in Movies/Farsnap and plays (12 MB + 40 MB, sha256 equal)
- [ ] Preview stays usable while a long video transfers (expect lower quality for a moment)
- [x] Burst 10 with Both: all 10 arrive in `Pictures/Farsnap/Burst_<date>/` on the remote, no snackbar per photo
- [x] Interval run: shots arrive as they're taken, into the run's folder (3 → 7 → 10 on both)
- [x] Link drop mid-video-transfer (walk away / kill Wi-Fi): no half file in the remote's gallery; after the reconnect the video arrives complete (Pixel Wi-Fi off 8 s at 13.6 MB: hidden .pending file only; rejoined without prompt, 41 MB arrived, sha256 equal)
- [ ] Remote phone almost full: "Couldn't save a copy on this phone…"; camera keeps its copy even with Remote only
- [x] A different remote connecting doesn't get the previous remote's queued shots (Pixel left, Flip shot, probe connected: nothing sent, camera kept it)
- [ ] Android 9 or lower remote (no storage permission): copy fails cleanly, camera keeps the shot

### Nearby: no-QR pairing (Wi-Fi Direct discovery + same Wi-Fi NSD)
Two real phones. Logs: `adb logcat -s FarsnapDiscovery FarsnapRemote FarsnapCamera`. Camera logs
"NSD advertised as …" on start (smoke-tested on the Pixel 4 XL, 2026-11-17).
- [x] Camera pairing sheet shows "Or pick this phone under Nearby and enter 123 456" under the QR
- [x] Remote rationale lists Camera + Nearby devices (no "Optional" tags: none is required) · [ ] Android 12 or lower shows Location
- [ ] Both phones on the same home Wi-Fi, remote never paired: camera shows up under "Nearby" (Wi-Fi icon) within ~5 s
- [ ] Tap it → code dialog; right code connects with no "connect to device" prompt, log says "via current network"
- [x] Wrong code → "That code didn't match…"; Scan again → camera still listed, right code works
- [x] Phones on different networks (or none): camera shows up with the hotspot icon within ~30 s; right code → Connect prompt → connected "via Wi-Fi Direct" (listed in 4 s; fixed: TXT record wasn't requested)
- [x] Remembered camera: open Be the remote with the camera screen up → connects by itself, no tap (log "Remembered camera … nearby, connecting") (9 s)
- [x] Remembered camera that fails to connect isn't retried in a loop (back on the scan screen, chip still works); Disconnect doesn't auto-connect right back either (fixed)
- [x] Forget (✕) on a nearby remembered camera lists it under Nearby at once (fixed)
- [x] Camera disappears from "Nearby" within ~1 min after its camera screen closes (Wi-Fi Direct: 60 s) · [ ] at once (NSD)
- [ ] While a remote is connected, a third phone doesn't see the camera under "Nearby"
- [x] Remote with Nearby devices denied: Wi-Fi Direct ones not listed, no auto-connect, chip still works · [ ] same-Wi-Fi cameras still listed
- [ ] Camera with Wi-Fi Direct unavailable (no permission): still listed over the same Wi-Fi
- [ ] Remote's own home Wi-Fi keeps working while the scan screen browses

### Camera UI layout (2026-11-17)
- [x] Top bar: Back · (Swap) · ratio 16:9/4:3 · flash (torch in Video) · timer · ⚙ Settings; ratio hidden in Video (Flip 5)
- [x] ⚙ opens a sheet at 3/5 height: "Photo"/"Video"/"Portrait" section, then "Both phones" (Save on, shutter sound, camera phone screen); no flash/timer/ratio rows
- [x] Drag the handle up → near full height; ✕ closes · [ ] drag down / tap outside closes
- [x] "Pro" chip next to the zoom pills opens the pro panel; chip turns into "✕ Pro"
- [ ] Same on the remote phone; small screens: Pro chip + zoom pills fit on one row

### Phone ↔ phone Wi-Fi Direct (`make p2p`)
Plug in both phones (unlocked, Wi-Fi on), run `make p2p`, tap Connect on the remote's prompt. First phone = camera;
swap with `CAMERA=<serial> REMOTE=<serial> make p2p`. Prints PASS/FAIL, join time, addresses, stream stats and
whether the remote kept its internet. Paste each result line here.
- [x] Pixel 4 XL remote → Flip 5 camera, different home Wi-Fi networks (manual, 2026-11-16)
- [x] `make p2p`: Flip 5 camera → Pixel 4 XL remote — PASS, join 20.8 s (no prompt), stream 720p 21 fps 51 ms (fixed: script read a stale link)
- [!] `make p2p` reversed: Pixel 4 XL camera → Flip 5 remote — FAIL: the Flip's join times out (prompt skipped as approved, no connect). Pixel's group was on 5 GHz (5180) because its home Wi-Fi had no internet; on 11-16 (2.4 GHz) the Flip did join. Fixed on the way: leftover own group (both owned 192.168.49.1), join scan "device busy" from Nearby discovery
- [~] Both phones with Wi-Fi on but not on any network (remote off-network passed; camera was on its home Wi-Fi)
- [ ] Both phones on the same home Wi-Fi (must still say "via Wi-Fi Direct", not "current network")
- [ ] Remote on mobile data only: join works, remote internet still works afterwards
- [ ] Decline the Connect prompt: remote log "join failed or declined", falls back to the current network (FAIL if none)
- [x] Second run without reinstall (`NO_INSTALL=1 make p2p`): no new prompt or a faster one (Android remembers the approval) — join 2.6 s, link 6 s
- [x] Remembered camera: back out on the remote, tap the "Or reconnect" chip → rejoins the group, no QR
- [x] Camera app restarted mid-session → remote rejoins the group and reconnects within ~5 s — was 30 s (camera tore down and recreated its group); now the camera reuses the system's leftover group: link 1 s after the camera is up, 9 s total incl. cold start
- [ ] Android 12 or lower phone as camera (Location permission path), if one is available

### Session gallery + share
Camera + remote paired. Default Save on = Camera (the remote fetches shots when they're opened).
- [ ] Camera phone: after the first shot a thumbnail button replaces "Open last photo"; tap → gallery opens on the newest shot
- [ ] Remote: thumbnail appears next to Disconnect within a second of each shot (fits beside the shutter on a small phone)
- [ ] Remote gallery opens on the newest shot: thumbnail first, "Getting full quality…" then %, then sharp; pinch / double-tap zoom shows full detail
- [ ] Swipe for older shots while at 1×; while zoomed in, a swipe pans instead
- [ ] Grid button shows all of this session's shots, newest first; tap one opens it
- [ ] Video: play button fetches (progress shown) then opens the system player; videos aren't fetched just by swiping past
- [ ] Share on a photo not fetched yet: fetches, then the share sheet opens; sharing to Messages / Drive sends the full-size file (same size as on the camera)
- [ ] Save on = Both / Remote: shots open at once (no fetch), share works; Remote only: camera's thumbnail drops off its gallery once sent, remote still has it
- [ ] Burst 10: all 10 show up in the remote's grid; opening one mid-burst still loads it
- [ ] Viewing a shot doesn't add a copy to the remote's phone gallery; review files are gone after leaving the remote screen (`adb shell run-as app.farsnap ls cache/review`)
- [ ] Shot deleted on the camera phone (Google Photos) → remote shows "Not on the camera phone anymore"
- [ ] Link drop mid-fetch: progress resets, completes after the reconnect
- [ ] A different remote connecting sees an empty gallery (no earlier shots)
- [ ] Live preview keeps moving while a photo is being fetched
