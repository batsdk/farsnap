#!/usr/bin/env python3
"""TCP relay that can throttle the camera -> remote direction, to test adaptive preview quality.

    emulator remote -> Mac:LISTEN (this relay) -> Mac:UPSTREAM (adb forward) -> camera phone

Starts at full speed. `kill -USR1 <pid>` (or `make slow`) toggles the limit on and off.

usage: slow_relay.py [--listen 47821] [--upstream 47820] [--kbps 600]
"""
import argparse, os, signal, socket, threading, time

limited = False


def toggle(*_):
    global limited
    limited = not limited
    print(f"relay: {'SLOW' if limited else 'full speed'}", flush=True)


def pipe(src, dst, rate_bytes):
    try:
        while True:
            data = src.recv(16384)
            if not data:
                break
            if rate_bytes and limited:
                # Pace in small slices so latency grows with frame size, like a real slow link.
                for i in range(0, len(data), 2048):
                    chunk = data[i:i + 2048]
                    dst.sendall(chunk)
                    time.sleep(len(chunk) / rate_bytes)
            else:
                dst.sendall(data)
    except OSError:
        pass
    finally:
        for s in (src, dst):
            try:
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--listen", type=int, default=47821)
    ap.add_argument("--upstream", type=int, default=47820)
    ap.add_argument("--kbps", type=int, default=600, help="limit when slow, in kilobits per second")
    a = ap.parse_args()
    signal.signal(signal.SIGUSR1, toggle)
    srv = socket.create_server(("0.0.0.0", a.listen), reuse_port=True)
    print(f"relay pid {os.getpid()}: :{a.listen} -> :{a.upstream}, slow = {a.kbps} kbit/s", flush=True)
    while True:
        client, _ = srv.accept()
        upstream = socket.create_connection(("127.0.0.1", a.upstream))
        for s in (client, upstream):
            s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        # Only camera -> remote (preview frames) is throttled; commands and acks stay fast.
        threading.Thread(target=pipe, args=(upstream, client, a.kbps * 1000 // 8), daemon=True).start()
        threading.Thread(target=pipe, args=(client, upstream, 0), daemon=True).start()


if __name__ == "__main__":
    main()
