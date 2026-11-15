# Farsnap

Free, offline remote camera: one phone shoots, the other controls it with a live preview.
No ads, no account, no paywall. Android (Kotlin + Compose) now, iOS (Swift) later; both speak [`docs/PROTOCOL.md`](docs/PROTOCOL.md).
Roadmap: [`todo.md`](todo.md).

## Develop (no Android Studio)

Open the repo in VSCodium. Tasks (Cmd+Shift+B) wrap `scripts/dev.sh`:

| Command | Does |
|---------|------|
| `scripts/dev.sh build` | Build debug APK |
| `scripts/dev.sh emu` | Boot the emulator |
| `scripts/dev.sh install [serial]` | Build, install and launch on all devices (or one) |
| `scripts/dev.sh link` | Phone = camera, emulator = remote. Remote connects to `10.0.2.2:47820` |
| `scripts/dev.sh link-rev` | Emulator = camera, phone = remote. Remote connects to `127.0.0.1:47820` |
| `scripts/dev.sh logs` | Logcat for the app |

Both links run over the USB cable — no Wi-Fi needed. The emulator has no Wi-Fi Direct or Bluetooth,
so real pairing (section 1 of the todo) needs two physical phones.

Testing without a second device:
- `scripts/fake_camera.py photo.jpg --code 123456` — fake camera on the Mac; emulator remote connects to `10.0.2.2`.
- `scripts/link_probe.py 127.0.0.1 47820 CODE --shoot` — fake remote; checks a real camera (after `adb forward tcp:47820 tcp:47820`).
