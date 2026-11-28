#!/bin/bash
set -Eeuo pipefail
export HOME=/root USER=root LANG=C.UTF-8
WIDTH="${1:-1280}"
HEIGHT="${2:-720}"
export DISPLAY=:1 XDG_RUNTIME_DIR=/tmp/xdg XDG_CURRENT_DESKTOP=KDE
export QT_X11_NO_MITSHM=1 QT_QPA_PLATFORM=xcb LIBGL_ALWAYS_SOFTWARE=1
export KWIN_COMPOSE=Q
FB=/tmp/ddd-sdl
mkdir -p "$FB" "$XDG_RUNTIME_DIR" /tmp/.X11-unix
chmod 700 "$FB" "$XDG_RUNTIME_DIR"
rm -f "$FB/input.ready" "$FB/Xvfb_screen0" /tmp/.X1-lock /tmp/.X11-unix/X1
export XAUTHORITY="$FB/Xauthority"
touch "$XAUTHORITY"
chmod 600 "$XAUTHORITY"
xauth -f "$XAUTHORITY" add "$DISPLAY" . "$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
XP= IP= PP=
cleanup() {
    rm -f "$FB/input.ready"
    for p in "$PP" "$IP" "$XP"; do
        if [ -n "$p" ]; then kill "$p" 2>/dev/null || true; fi
    done
}
trap cleanup EXIT
trap 'exit 130' INT TERM
echo "[SDL] Xvfb $WIDTH x $HEIGHT, framebuffer mmap."
Xvfb "$DISPLAY" -screen 0 "${WIDTH}x${HEIGHT}x24" -fbdir "$FB" -nolisten tcp -auth "$XAUTHORITY" +extension XTEST &
XP=$!
for i in $(seq 1 30); do
    if xdpyinfo >/dev/null 2>&1 && [ -s "$FB/Xvfb_screen0" ]; then break; fi
    kill -0 "$XP" || exit 1
    sleep 1
done
xdpyinfo >/dev/null 2>&1
test -s "$FB/Xvfb_screen0"
python3 /root/sdl-input.py "$FB" &
IP=$!
echo "[SDL] Démarrage du bureau Plasma X11."
dbus-run-session -- startplasma-x11 &
PP=$!
# Stop the session when any required process exits.
wait -n "$XP" "$IP" "$PP"
