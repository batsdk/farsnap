#!/usr/bin/env python3
"""Minimal Farsnap remote speaking docs/PROTOCOL.md. Checks a camera end to end.

usage: link_probe.py HOST PORT CODE [--frames N] [--shoot] [--pause]
"""
import argparse, json, socket, struct, sys, time, uuid

CONTROL, PREVIEW, PING, PONG = 0x01, 0x02, 0x04, 0x05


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


def check_pause(s):
    send_json(s, {"t": "preview", "on": False})
    paused = frames_during(s, 3)
    send_json(s, {"t": "preview", "on": True})
    resumed = frames_during(s, 3)
    print(f"pause: {paused} frames while off (in-flight only, expect <= 2), {resumed} in 3 s after on")
    if paused > 2 or resumed < 10:
        sys.exit("pause check FAILED")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("host"); ap.add_argument("port", type=int); ap.add_argument("code")
    ap.add_argument("--frames", type=int, default=30)
    ap.add_argument("--shoot", action="store_true")
    ap.add_argument("--pause", action="store_true", help="check preview off/on (remote app hidden)")
    a = ap.parse_args()

    s = socket.create_connection((a.host, a.port), timeout=10)
    send_json(s, {"t": "hello", "v": 1, "role": "remote", "name": "link-probe",
                  "id": str(uuid.uuid4()), "platform": "probe", "code": a.code})
    ftype, payload = recv(s)
    reply = json.loads(payload)
    print("handshake:", reply)
    if reply.get("t") != "welcome":
        sys.exit(1)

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
