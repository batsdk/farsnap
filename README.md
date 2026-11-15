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
| `make all` | Install on Samsung + emulator and set up the USB link |
| `make pair` | Samsung = camera → emulator remote connects (sends the QR link over adb) |
| `make pair-rev` | Emulator = camera → Samsung remote connects (after `make link-rev`) |
| `scripts/dev.sh logs` | Logcat for the app |

Real users pair by scanning the camera's QR code. The emulator can't scan or join Wi-Fi Direct,
so `make pair` reads the QR link from the camera's log and opens it on the emulator over USB.
Real phone-to-phone pairing needs two physical phones.

Testing adaptive preview quality: `make relay` (in its own terminal), then `make pair PORT=47821`,
then `make slow` to toggle a 600 kbit/s limit (`KBPS=` to change). Watch with `make logs`.
`make test` runs the JVM unit tests.

Testing without a second device:
- `scripts/fake_camera.py photo.jpg --code 123456` — fake camera on the Mac; emulator remote connects to `10.0.2.2`.
- `scripts/link_probe.py 127.0.0.1 47820 CODE --shoot` — fake remote; checks a real camera (after `adb forward tcp:47820 tcp:47820`).
