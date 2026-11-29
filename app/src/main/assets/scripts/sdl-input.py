#!/usr/bin/env python3
import ctypes as C
import os, secrets, socket, struct, sys
from pathlib import Path

def fn(lib, name, restype, *args):
    f = getattr(lib, name)
    f.restype = restype
    f.argtypes = args
    return f

x = C.CDLL("libX11.so.6")
xt = C.CDLL("libXtst.so.6")
P, I, U, L = C.c_void_p, C.c_int, C.c_uint, C.c_ulong
display = fn(x, "XOpenDisplay", P, C.c_char_p)(None)
if not display:
    raise SystemExit("SDL input: cannot open X11 display")
flush = fn(x, "XFlush", I, P)
keycode = fn(x, "XKeysymToKeycode", C.c_ubyte, P, L)
keysym = fn(x, "XkbKeycodeToKeysym", L, P, C.c_ubyte, I, I)
motion = fn(xt, "XTestFakeMotionEvent", I, P, I, I, I, L)
button = fn(xt, "XTestFakeButtonEvent", I, P, U, I, L)
key = fn(xt, "XTestFakeKeyEvent", I, P, U, I, L)
pressed_keys, pressed_buttons = set(), set()

def text_char(cp):
    symbol = cp if cp < 256 else (0x01000000 | cp)
    k = keycode(display, symbol)
    if not k:
        return
    shift = keycode(display, 0xffe1)
    needs_shift = keysym(display, k, 0, 0) != symbol and keysym(display, k, 0, 1) == symbol
    if needs_shift and shift not in pressed_keys:
        key(display, shift, 1, 0)
    key(display, k, 1, 0)
    key(display, k, 0, 0)
    if needs_shift and shift not in pressed_keys:
        key(display, shift, 0, 0)

def exact(s, n):
    data = bytearray()
    while len(data) < n:
        part = s.recv(n - len(data))
        if not part:
            return None
        data.extend(part)
    return data

directory = Path(sys.argv[1])
token = secrets.token_hex(16)
with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as server:
    server.bind(("127.0.0.1", 0))
    server.listen(2)
    path = directory / "input.ready"
    tmp = directory / "input.tmp"
    tmp.write_text(f"{server.getsockname()[1]} {token}\n")
    os.chmod(tmp, 0o600)
    tmp.replace(path)
    print("[SDL] Local input ready.", flush=True)
    while True:
        client, _ = server.accept()
        with client:
            try:
                client.settimeout(3)
                auth = exact(client, 32)
                if auth is None or not secrets.compare_digest(bytes(auth), token.encode()):
                    continue
                client.settimeout(None)
                while True:
                    packet = exact(client, 16)
                    if packet is None:
                        break
                    kind, a, b, c = struct.unpack("<iiii", packet)
                    if kind == 1:
                        motion(display, -1, a, b, 0)
                    elif kind == 2 and 1 <= a <= 3:
                        button(display, a, bool(b), 0)
                        (pressed_buttons.add if b else pressed_buttons.discard)(a)
                    elif kind == 3:
                        for direction, count in ((4 if a > 0 else 5, abs(a)), (7 if b > 0 else 6, abs(b))):
                            for _ in range(min(count, 12)):
                                button(display, direction, 1, 0)
                                button(display, direction, 0, 0)
                    elif kind == 4:
                        k = keycode(display, a)
                        if k:
                            key(display, k, bool(b), 0)
                            (pressed_keys.add if b else pressed_keys.discard)(k)
                    elif kind == 5 and 0 < a <= 0x10ffff:
                        text_char(a)
                    flush(display)
            except (OSError, ValueError):
                pass
            finally:
                for k in pressed_keys:
                    key(display, k, 0, 0)
                for b in pressed_buttons:
                    button(display, b, 0, 0)
                pressed_keys.clear()
                pressed_buttons.clear()
                flush(display)
