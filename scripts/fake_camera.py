#!/usr/bin/env python3
"""Fake Farsnap camera: streams a still JPEG as preview and answers the shutter.
Lets you test the remote UI on the emulator with no phone (connect to 10.0.2.2).

usage: fake_camera.py IMAGE.jpg [--port 47820] [--code 123456]
"""
import argparse, json, socket, struct, threading, time

CONTROL, PREVIEW, PING, PONG = 0x01, 0x02, 0x04, 0x05


def recv_exact(c, n):
    buf = b""
    while len(buf) < n:
        chunk = c.recv(n - len(buf))
        if not chunk:
            raise ConnectionError("closed")
        buf += chunk
    return buf


def recv(c):
    t, n = struct.unpack(">BI", recv_exact(c, 5))
    return t, recv_exact(c, n)


def send(c, lock, t, payload):
    with lock:
        c.sendall(struct.pack(">BI", t, len(payload)) + payload)


def serve(c, jpeg, code):
    lock = threading.Lock()
    t, payload = recv(c)
    hello = json.loads(payload)
    if hello.get("code") != code:
        send(c, lock, CONTROL, json.dumps({"t": "reject", "reason": "bad_code"}).encode())
        return
    send(c, lock, CONTROL, json.dumps({"t": "welcome", "v": 1, "name": "Fake camera", "id": "fake", "platform": "probe"}).encode())
    print("remote connected:", hello.get("name"))
    in_flight = [0]
    cv = threading.Condition()

    def stream():
        seq = 0
        while True:
            with cv:
                cv.wait_for(lambda: in_flight[0] < 2)
                in_flight[0] += 1
            seq += 1
            send(c, lock, PREVIEW, struct.pack(">iH", seq, 0) + jpeg)
            time.sleep(1 / 15)

    threading.Thread(target=stream, daemon=True).start()
    while True:
        t, payload = recv(c)
        if t == PING:
            send(c, lock, PONG, b"")
        elif t == CONTROL:
            msg = json.loads(payload)
            if msg["t"] == "preview.ack":
                with cv:
                    in_flight[0] = max(0, in_flight[0] - 1); cv.notify()
            else:
                print("command:", msg)
                if msg["t"] == "capture.photo":
                    send(c, lock, CONTROL, json.dumps({"t": "capture.done", "id": msg["id"], "name": "fake.jpg"}).encode())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("image"); ap.add_argument("--port", type=int, default=47820); ap.add_argument("--code", default="123456")
    a = ap.parse_args()
    jpeg = open(a.image, "rb").read()
    srv = socket.create_server(("0.0.0.0", a.port), reuse_port=True)
    print(f"fake camera on :{a.port}, code {a.code}")
    while True:
        c, _ = srv.accept()
        try:
            serve(c, jpeg, a.code)
        except (ConnectionError, OSError) as e:
            print("remote gone:", e)
        finally:
            c.close()


if __name__ == "__main__":
    main()
