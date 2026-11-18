#!/usr/bin/env python3
"""Minimal Farsnap remote speaking docs/PROTOCOL.md. Checks a camera end to end.

usage: link_probe.py HOST PORT CODE [--frames N] [--shoot] [--pause] [--burst N] [--interval SEC:SHOTS]
                     [--video SEC [--video-quality 2160p|1080p|720p] [--video-fps 30|60]] [--transfer [--video SEC]]
                     [--gallery]

Without --transfer the probe turns the camera's "Save on remote" off, so other checks don't wait on copies.
"""
import argparse, hashlib, json, socket, struct, sys, time, uuid

CONTROL, PREVIEW, MEDIA, PING, PONG = 0x01, 0x02, 0x03, 0x04, 0x05


def send(sock, ftype, payload):
    sock.sendall(struct.pack(">BI", ftype, len(payload)) + payload)


def send_json(sock, obj):
    send(sock, CONTROL, json.dumps(obj).encode())


def recv_exact(sock, n):
    buf = b""
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise ConnectionError("closed")
        buf += chunk
    return buf


def recv(sock):
    ftype, length = struct.unpack(">BI", recv_exact(sock, 5))
    return ftype, recv_exact(sock, length)


def frames_during(s, seconds):
    """Counts preview frames for a while, acking them like a real remote."""
    s.settimeout(0.2)
    n, end = 0, time.time() + seconds
    while time.time() < end:
        try:
            ftype, payload = recv(s)
        except socket.timeout:
            continue
        if ftype == PREVIEW:
            n += 1
            send_json(s, {"t": "preview.ack", "seq": struct.unpack(">i", payload[:4])[0]})
        elif ftype == PING:
            send(s, PONG, b"")
    s.settimeout(10)
    return n


def check_transfer(s, video_seconds=None):
    """Shoots a photo (or records a video) and receives its full-quality copy, verifying offsets and sha256."""
    send_json(s, {"t": "set", "saveOnRemote": True, "mode": "video" if video_seconds else "photo"})
    frames_during(s, 1.5)
    send_json(s, {"t": "capture.photo", "id": 7})
    if video_seconds:
        frames_during(s, video_seconds)
        send_json(s, {"t": "capture.photo", "id": 8})
    s.settimeout(1)
    begin, digest, got, started, end = None, None, 0, None, time.time() + 120
    while time.time() < end:
        try:
            ftype, payload = recv(s)
        except socket.timeout:
            continue
        if ftype == PREVIEW:
            send_json(s, {"t": "preview.ack", "seq": struct.unpack(">i", payload[:4])[0]})
        elif ftype == PING:
            send(s, PONG, b"")
        elif ftype == MEDIA and begin:
            tid, offset = struct.unpack(">iq", payload[:12])
            if tid != begin["transferId"] or offset != got:
                sys.exit(f"transfer FAILED: chunk {tid}@{offset}, expected {begin['transferId']}@{got}")
            digest.update(payload[12:]); got += len(payload) - 12
        elif ftype == CONTROL:
            msg = json.loads(payload)
            if msg["t"] == "media.begin":
                begin, digest, got, started = msg, hashlib.sha256(), 0, time.time()
                print("transfer: begin", {k: msg.get(k) for k in ("name", "kind", "mime", "size", "folder")})
            elif msg["t"] == "media.end" and begin:
                ok = got == begin["size"] and digest.hexdigest() == msg["sha256"]
                send_json(s, {"t": "media.received", "transferId": msg["transferId"], "ok": ok})
                dt = max(time.time() - started, 1e-3)
                print(f"transfer: {got} bytes in {dt:.1f} s ({got / dt / 1e6:.1f} MB/s), sha256 {'ok' if ok else 'MISMATCH'}")
                s.settimeout(10)
                if not ok:
                    sys.exit("transfer FAILED")
                return
            elif msg["t"] == "error":
                sys.exit(f"transfer FAILED: {msg}")
    sys.exit("transfer FAILED: nothing arrived in 2 min")


def check_gallery(s):
    """Shoots with Save on remote off: expects media.shot with a thumbnail, then fetches it with media.get
    (review transfer, sha256 checked), and checks that an unknown shot is refused."""
    send_json(s, {"t": "set", "mode": "photo", "saveOnCamera": True, "saveOnRemote": False})
    frames_during(s, 1.5)
    send_json(s, {"t": "capture.photo", "id": 9})
    s.settimeout(1)
    shot, begin, digest, got, asked_missing, end = None, None, None, 0, False, time.time() + 60
    while time.time() < end:
        try:
            ftype, payload = recv(s)
        except socket.timeout:
            continue
        if ftype == PREVIEW:
            send_json(s, {"t": "preview.ack", "seq": struct.unpack(">i", payload[:4])[0]})
        elif ftype == PING:
            send(s, PONG, b"")
        elif ftype == MEDIA and begin:
            digest.update(payload[12:]); got += len(payload) - 12
        elif ftype == CONTROL:
            msg = json.loads(payload)
            if msg["t"] == "media.shot" and shot is None:
                shot = msg["shot"]
                print(f"gallery: media.shot {msg['name']} ({msg['kind']}), thumb {len(msg.get('thumb') or '') * 3 // 4} bytes")
                send_json(s, {"t": "media.get", "shot": shot})
            elif msg["t"] == "media.begin":
                if not msg.get("review") or msg.get("shot") != shot:
                    sys.exit(f"gallery FAILED: unexpected {msg}")
                begin, digest, got, started = msg, hashlib.sha256(), 0, time.time()
            elif msg["t"] == "media.end" and begin:
                ok = got == begin["size"] and digest.hexdigest() == msg["sha256"]
                send_json(s, {"t": "media.received", "transferId": msg["transferId"], "ok": ok})
                print(f"gallery: fetched {got} bytes in {time.time() - started:.1f} s, sha256 {'ok' if ok else 'MISMATCH'}")
                if not ok:
                    sys.exit("gallery FAILED")
                send_json(s, {"t": "media.get", "shot": 1}); asked_missing = True
            elif msg["t"] == "media.unavailable" and asked_missing:
                print("gallery: unknown shot refused (media.unavailable)")
                s.settimeout(10)
                return
            elif msg["t"] == "error":
                sys.exit(f"gallery FAILED: {msg}")
    sys.exit("gallery FAILED: " + ("no media.shot" if shot is None else "fetch didn't finish") + " within 1 min")


def check_pause(s):
    send_json(s, {"t": "preview", "on": False})
    paused = frames_during(s, 3)
    send_json(s, {"t": "preview", "on": True})
    resumed = frames_during(s, 3)
    print(f"pause: {paused} frames while off (in-flight only, expect <= 2), {resumed} in 3 s after on")
    if paused > 2 or resumed < 10:
        sys.exit("pause check FAILED")


def check_video(s, seconds, video_settings):
    """Video mode: start recording, count preview frames while it records, stop, expect capture.done."""
    send_json(s, {"t": "set", "mode": "video", **video_settings})
    frames_during(s, 2.5)  # rebind to the video use case
    send_json(s, {"t": "capture.photo", "id": 7})
    s.settimeout(0.3)
    frames, recording_seen, saved, start = 0, False, False, time.time()
    settled = None
    stopped_at = None
    while time.time() - start < seconds + 15:
        if recording_seen and stopped_at is None and time.time() - start > seconds:
            send_json(s, {"t": "capture.photo", "id": 7})  # stop
            stopped_at = time.time()
        try:
            ftype, payload = recv(s)
        except socket.timeout:
            continue
        if ftype == PREVIEW:
            if recording_seen and stopped_at is None:
                frames += 1
            send_json(s, {"t": "preview.ack", "seq": struct.unpack(">i", payload[:4])[0]})
        elif ftype == PING:
            send(s, PONG, b"")
        elif ftype == CONTROL:
            msg = json.loads(payload)
            if msg["t"] == "state" and msg["camera"].get("recording"):
                recording_seen = True
                settled = (msg["camera"].get("videoQuality"), msg["camera"].get("videoFps"))
            elif msg["t"] in ("capture.done", "error"):
                print("video:", msg)
                saved = msg["t"] == "capture.done"
                break
    s.settimeout(10)
    fps = frames / seconds
    print(f"video: recording={'yes' if recording_seen else 'NO'}, preview while recording {frames} frames ({fps:.1f} fps), saved={saved}")
    if settled:
        # The camera steps down (60 -> 30 fps, then a smaller size) when the phone can't run the request.
        print(f"video: recorded as {settled[0]} {settled[1]} fps (asked {video_settings or 'defaults'})")
    send_json(s, {"t": "set", "mode": "photo"})
    frames_during(s, 2)
    if not (recording_seen and saved and fps > 5):
        sys.exit("video check FAILED")


def check_sequence(s, settings, expected, timeout):
    """Sets a drive mode, presses the shutter once, and counts capture.done until the run ends."""
    send_json(s, {"t": "set", **settings})
    time.sleep(1.5)  # drive change may rebind the camera (burst switches capture mode)
    send_json(s, {"t": "capture.photo", "id": 42})
    saved, running_seen, start = 0, False, time.time()
    s.settimeout(0.5)
    while time.time() - start < timeout:
        try:
            ftype, payload = recv(s)
        except socket.timeout:
            continue
        if ftype == PREVIEW:
            send_json(s, {"t": "preview.ack", "seq": struct.unpack(">i", payload[:4])[0]})
        elif ftype == PING:
            send(s, PONG, b"")
        elif ftype == CONTROL:
            msg = json.loads(payload)
            if msg["t"] == "capture.done":
                saved += 1
            elif msg["t"] == "state":
                running = msg["camera"].get("sequenceRunning")
                running_seen |= bool(running)
                if running_seen and not running:
                    break
    s.settimeout(10)
    elapsed = time.time() - start
    print(f"{settings['drive']}: {saved}/{expected} saved in {elapsed:.1f}s ({saved / elapsed:.1f} shots/s)")
    send_json(s, {"t": "set", "drive": "single"})
    if saved != expected:
        sys.exit(f"{settings['drive']} check FAILED")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("host"); ap.add_argument("port", type=int); ap.add_argument("code")
    ap.add_argument("--frames", type=int, default=30)
    ap.add_argument("--shoot", action="store_true")
    ap.add_argument("--pause", action="store_true", help="check preview off/on (remote app hidden)")
    ap.add_argument("--burst", type=int, help="shoot a burst of N (5/10/20) and count saved photos")
    ap.add_argument("--interval", help="SEC:SHOTS, e.g. 2:3 — run an interval and count saved photos (SHOTS: 10, 30, 100)")
    ap.add_argument("--video", type=int, help="record N seconds in Video mode; count preview frames while recording")
    ap.add_argument("--video-quality", choices=["2160p", "1080p", "720p"], help="video size for --video")
    ap.add_argument("--video-fps", type=int, choices=[30, 60], help="frame rate for --video (60 only where offered)")
    ap.add_argument("--transfer", action="store_true", help="shoot (or record with --video) and verify the copy sent to the remote")
    ap.add_argument("--gallery", action="store_true", help="shoot, then fetch the shot for the gallery (media.shot / media.get)")
    ap.add_argument("--state", action="store_true", help="print the camera's capabilities and exit")
    a = ap.parse_args()

    s = socket.create_connection((a.host, a.port), timeout=10)
    send_json(s, {"t": "hello", "v": 1, "role": "remote", "name": "link-probe",
                  "id": str(uuid.uuid4()), "platform": "probe", "code": a.code})
    ftype, payload = recv(s)
    reply = json.loads(payload)
    print("handshake:", reply)
    if reply.get("t") != "welcome":
        sys.exit(1)
    if not a.transfer:
        send_json(s, {"t": "set", "saveOnCamera": True, "saveOnRemote": False})

    if a.state:
        while True:
            ftype, payload = recv(s)
            if ftype == CONTROL and json.loads(payload)["t"] == "state":
                cam = json.loads(payload)["camera"]
                for k in ["modes", "hasHdr", "manualSupported", "isoMin", "isoMax", "shutterMinNs", "shutterMaxNs",
                          "focusMax", "wbModes", "resolutions", "videoQualities", "videoFpsOptions", "hasFront", "hasFlash", "zoomMin", "zoomMax"]:
                    print(f"  {k:16} {cam.get(k)}")
                return

    frames, size, start, shot_sent = 0, 0, time.time(), False
    while True:
        ftype, payload = recv(s)
        if ftype == PREVIEW:
            seq, rot = struct.unpack(">iH", payload[:6])
            assert payload[6:8] == b"\xff\xd8", "not a JPEG"
            frames += 1; size += len(payload) - 6
            send_json(s, {"t": "preview.ack", "seq": seq})
            if frames == a.frames:
                dt = time.time() - start
                print(f"preview: {frames} frames, {frames/dt:.1f} fps, avg {size//frames//1024} KiB, rotation {rot}")
                if a.pause:
                    check_pause(s)
                if a.gallery:
                    check_gallery(s)
                if a.transfer:
                    check_transfer(s, a.video)
                    return
                if a.video:
                    video_settings = {k: v for k, v in (("videoQuality", a.video_quality), ("videoFps", a.video_fps)) if v}
                    check_video(s, a.video, video_settings)
                if a.burst and a.burst not in (5, 10, 20):
                    sys.exit("--burst needs 5, 10 or 20")
                if a.burst:
                    check_sequence(s, {"drive": "burst", "burstCount": a.burst}, a.burst, timeout=30)
                if a.interval:
                    sec, shots = (int(x) for x in a.interval.split(":"))
                    # The camera ignores values outside its option lists (and keeps its default).
                    if sec not in (2, 5, 10, 30, 60) or shots not in (10, 30, 100):
                        sys.exit("--interval needs SEC in 2/5/10/30/60 and SHOTS in 10/30/100")
                    check_sequence(s, {"drive": "interval", "intervalSec": sec, "intervalShots": shots}, shots, timeout=sec * shots + 20)
                if not a.shoot:
                    return
                send_json(s, {"t": "capture.photo", "id": 1}); shot_sent = True
        elif ftype == CONTROL:
            msg = json.loads(payload)
            print("control:", msg)
            if shot_sent and msg.get("t") in ("capture.done", "error"):
                return
        elif ftype == PING:
            send(s, PONG, b"")


if __name__ == "__main__":
    main()
