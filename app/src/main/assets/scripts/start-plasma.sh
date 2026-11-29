#!/bin/bash
set -Eeuo pipefail
export HOME=/root USER=root LOGNAME=root SHELL=/bin/bash LANG=C.UTF-8

# PRoot presents uid 0 but may retain Android supplementary group IDs.
# Give unknown numeric IDs local names without changing real Android permissions.
if [ -w /etc/group ]; then
    for gid in $(id -G); do
        case "$gid" in ''|*[!0-9]*) continue ;; esac
        if ! getent group "$gid" >/dev/null 2>&1; then
            name="android_gid_$gid"
            if ! getent group "$name" >/dev/null 2>&1; then
                printf '%s:x:%s:\n' "$name" "$gid" >> /etc/group
            fi
        fi
    done
fi

# Define a default Konsole profile for fresh installations, without replacing
# any existing user profile. Inherited SHELL also fixes existing default shells.
mkdir -p "$HOME/.local/share/konsole" "$HOME/.config"
if [ ! -e "$HOME/.config/konsolerc" ] && [ ! -e "$HOME/.local/share/konsole/Ubuntu Bash.profile" ]; then
    cat > "$HOME/.local/share/konsole/Ubuntu Bash.profile" <<'EOF'
[General]
Name=Ubuntu Bash
Command=/bin/bash
Parent=FALLBACK/
EOF
    printf '[Desktop Entry]\nDefaultProfile=Ubuntu Bash.profile\n' > "$HOME/.config/konsolerc"
fi

WIDTH="${1:-1280}"
HEIGHT="${2:-720}"
SESSION="${3:?Identifiant de session manquant}"
[[ "$SESSION" =~ ^[a-f0-9]{12}$ ]] || exit 1
FB="/tmp/ddd-sdl-$SESSION"
export XDG_RUNTIME_DIR="$FB/xdg" XDG_CURRENT_DESKTOP=KDE
export QT_X11_NO_MITSHM=1 QT_QPA_PLATFORM=xcb LIBGL_ALWAYS_SOFTWARE=1
export KWIN_COMPOSE=N
export DDD_SESSION_DIR="$FB"
# Xvfb does not require an OpenGL compositor for window decorations.
if command -v kwriteconfig5 >/dev/null; then
    kwriteconfig5 --file kwinrc --group Compositing --key Enabled false
fi
mkdir -p "$FB" "$XDG_RUNTIME_DIR" /tmp/.X11-unix
chmod 700 "$FB" "$XDG_RUNTIME_DIR"
export XAUTHORITY="$FB/Xauthority"
touch "$XAUTHORITY"
chmod 600 "$XAUTHORITY"
XP= IP= PP= WP=
cleanup() {
    trap - EXIT
    rm -f "$FB/input.ready"
    for p in "$WP" "$PP" "$IP" "$XP"; do
        if [ -n "$p" ]; then kill -TERM "$p" 2>/dev/null || true; fi
    done
    for p in "$WP" "$PP" "$IP" "$XP"; do
        if [ -n "$p" ]; then wait "$p" 2>/dev/null || true; fi
    done
    echo "[SDL] Session terminée."
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# Each attempt uses a new display number. Do not unlink another X server's
# lock or socket: Android abstract Unix sockets can outlive a previous session.
READY=0
for attempt in $(seq 1 8); do
    NUMBER=$((100 + RANDOM % 900))
    export DISPLAY=":$NUMBER"
    if [ -e "/tmp/.X$NUMBER-lock" ] || [ -S "/tmp/.X11-unix/X$NUMBER" ]; then
        continue
    fi
    xauth -f "$XAUTHORITY" add "$DISPLAY" . "$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
    rm -f "$FB/Xvfb_screen0"
    echo "[SDL] Essai Xvfb $DISPLAY ($WIDTH x $HEIGHT)."
    Xvfb "$DISPLAY" -screen 0 "${WIDTH}x${HEIGHT}x24" -fbdir "$FB" -nolisten tcp -auth "$XAUTHORITY" +extension XTEST >"$FB/xvfb.log" 2>&1 &
    XP=$!
    for tick in $(seq 1 30); do
        if [ -e "$FB/stop.request" ]; then exit 0; fi
        if ! kill -0 "$XP" 2>/dev/null; then break; fi
        if [ -s "$FB/Xvfb_screen0" ] && timeout 2 xdpyinfo >/dev/null 2>&1; then
            READY=1
            break
        fi
        sleep 0.3
    done
    if [ "$READY" = 1 ]; then break; fi
    cat "$FB/xvfb.log"
    kill -TERM "$XP" 2>/dev/null || true
    wait "$XP" 2>/dev/null || true
    XP=
    echo "[SDL] Affichage indisponible, nouvel essai."
done
if [ "$READY" != 1 ]; then
    echo "[SDL] Aucun affichage X11 disponible."
    exit 1
fi
echo "[SDL] Affichage $DISPLAY prêt."
python3 /root/sdl-input.py "$FB" &
IP=$!
dbus-run-session -- bash -c '
    startplasma-x11 &
    plasma=$!
    trap "kill -TERM $plasma 2>/dev/null || true" EXIT
    # Plasma can launch even if KWin failed; wait for an EWMH window manager.
    for i in $(seq 1 20); do
        if xprop -root _NET_SUPPORTING_WM_CHECK 2>/dev/null | grep -Eq "0x[1-9a-fA-F][0-9a-fA-F]*"; then
            echo "[Plasma] Gestionnaire de fenêtres actif."
            break
        fi
        kill -0 "$plasma" 2>/dev/null || exit 1
        sleep 1
    done
    if ! xprop -root _NET_SUPPORTING_WM_CHECK 2>/dev/null | grep -Eq "0x[1-9a-fA-F][0-9a-fA-F]*"; then
        echo "[Plasma] Relance de KWin X11 sans composition."
        kwin_x11 --replace > "$DDD_SESSION_DIR/kwin.log" 2>&1 &
        sleep 3
        if ! xprop -root _NET_SUPPORTING_WM_CHECK 2>/dev/null | grep -Eq "0x[1-9a-fA-F][0-9a-fA-F]*"; then
            echo "[Plasma] KWin non détecté. Journal :"
            cat "$DDD_SESSION_DIR/kwin.log" || true
        fi
    fi
    wait "$plasma"
' &
PP=$!
# Explicit graceful shutdown request from Android.
(
    while [ ! -e "$FB/stop.request" ]; do sleep 0.25; done
) &
WP=$!
wait -n "$XP" "$IP" "$PP" "$WP" || true
if [ ! -e "$FB/stop.request" ]; then
    echo "[SDL] Un composant de la session s'est arrêté."
    exit 1
fi
