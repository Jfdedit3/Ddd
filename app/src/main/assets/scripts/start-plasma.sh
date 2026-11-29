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
# Install missing X11 window manager / Breeze decoration only once.
# The original minimal rootfs used --no-install-recommends.
missing=()
for package in kwin-x11 kwin-style-breeze; do
    if [ "$(dpkg-query -W -f='${Status}' "$package" 2>/dev/null || true)" != "install ok installed" ]; then
        missing+=("$package")
    fi
done
if [ "${#missing[@]}" -gt 0 ]; then
    echo "[Plasma] Installation des décorations manquantes : ${missing[*]}"
    export DEBIAN_FRONTEND=noninteractive
    apt-get update
    apt-get -y --no-remove --no-install-recommends install "${missing[@]}"
fi
# Minimal Plasma images lack QML dependencies used by System Settings.
# Repair on existing installations without replacing the rootfs.
if ! dpkg-query -W -f='${Status}' qml-module-org-kde-kcm 2>/dev/null | grep -qx 'install ok installed'; then
    echo "[Plasma] Installation du module de paramètres org.kde.kcm..."
    if apt-get update && apt-get -y --no-remove --no-install-recommends install qml-module-org-kde-kcm; then
        echo "[Plasma] Module QML org.kde.kcm installé."
    else
        echo "[Plasma] Module de paramètres non installé ; nouvelle tentative au prochain démarrage."
    fi
fi
command -v kwin_x11 >/dev/null
command -v kwriteconfig5 >/dev/null
# No systemd user manager under PRoot.
kwriteconfig5 --file startkderc --group General --key systemdBoot false

# Android is responsible for locking the physical device. The root account
# inside PRoot has no usable PAM login; automatic KDE locking can trap users.
for cfg in kscreenlockerrc powermanagementprofilesrc; do
    if [ -f "$HOME/.config/$cfg" ] && [ ! -e "$HOME/.config/$cfg.ddd-idle-backup" ]; then
        cp -p "$HOME/.config/$cfg" "$HOME/.config/$cfg.ddd-idle-backup"
    fi
done
kwriteconfig5 --file kscreenlockerrc --group Daemon --key Autolock false
kwriteconfig5 --file kscreenlockerrc --group Daemon --key LockOnResume false
kwriteconfig5 --file kscreenlockerrc --group Daemon --key LockOnStart false
for profile in AC Battery LowBattery; do
    for action in DPMSControl DimDisplay SuspendSession; do
        kwriteconfig5 --file powermanagementprofilesrc --group "$profile" --group "$action" --key idleTime --delete
    done
    kwriteconfig5 --file powermanagementprofilesrc --group "$profile" --group SuspendSession --key suspendType 0
done
echo "[Plasma] Verrouillage automatique désactivé ; Android gère la sécurité de l'écran."

# Preserve the original config once; only change decoration-related keys.
mkdir -p "$HOME/.config"
if [ -f "$HOME/.config/kwinrc" ] && [ ! -e "$HOME/.config/kwinrc.ddd-decoration-backup" ]; then
    cp -p "$HOME/.config/kwinrc" "$HOME/.config/kwinrc.ddd-decoration-backup"
fi
kwriteconfig5 --file kwinrc --group Compositing --key Enabled false
kwriteconfig5 --file kwinrc --group Windows --key BorderlessMaximizedWindows false
kwriteconfig5 --file kwinrc --group org.kde.kdecoration2 --key library org.kde.breeze
kwriteconfig5 --file kwinrc --group org.kde.kdecoration2 --key theme Breeze
kwriteconfig5 --file kwinrc --group org.kde.kdecoration2 --key NoPlugin false
kwriteconfig5 --file kwinrc --group org.kde.kdecoration2 --key ButtonsOnRight IAX
kwriteconfig5 --file kwinrc --group org.kde.kdecoration2 --key ButtonsOnLeft M
kwriteconfig5 --file kwinrc --group org.kde.kdecoration2 --key BorderSize Normal
kwriteconfig5 --file kwinrc --group org.kde.kdecoration2 --key BorderSizeAuto false
echo "[Plasma] Breeze : réduire, agrandir/restaurer, fermer."
# Apply a touch-friendly dark desktop once, preserving later customizations.
if [ ! -e "$HOME/.config/.ddd-theme-v1" ]; then
    for cfg in kdeglobals plasmarc kcminputrc; do
        if [ -f "$HOME/.config/$cfg" ]; then cp -n "$HOME/.config/$cfg" "$HOME/.config/$cfg.ddd-theme-backup"; fi
    done
    if command -v plasma-apply-colorscheme >/dev/null; then
        plasma-apply-colorscheme BreezeDark >/dev/null 2>&1 || true
    fi
    kwriteconfig5 --file plasmarc --group Theme --key name breeze-dark
    kwriteconfig5 --file kdeglobals --group Icons --key Theme breeze-dark
    kwriteconfig5 --file kdeglobals --group General --key font 'Noto Sans,11,-1,5,50,0,0,0,0,0'
    kwriteconfig5 --file kdeglobals --group General --key menuFont 'Noto Sans,11,-1,5,50,0,0,0,0,0'
    kwriteconfig5 --file kcminputrc --group Mouse --key cursorSize 32
    kwriteconfig5 --file kdeglobals --group KDE --key SingleClick false
    touch "$HOME/.config/.ddd-theme-v1"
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
# Disable the virtual X server screensaver and DPMS, not Android screen sleep.
if command -v xset >/dev/null; then
    xset s off || true
    xset s noblank || true
    if xdpyinfo -queryExtensions 2>/dev/null | grep -q "DPMS"; then xset -dpms || true; fi
fi
# Start KWin inside the same D-Bus session BEFORE opening Plasma applications.
# Check an actual decorated test window, not just the WM root property.
dbus-run-session -- bash -s <<'DDD_DESKTOP' &
set -u
wm=
plasma=
probe=
input=
notice=
cleanup_desktop() {
    for pid in "$notice" "$input" "$probe" "$plasma" "$wm"; do
        [ -z "$pid" ] || kill -TERM "$pid" 2>/dev/null || true
    done
}
trap cleanup_desktop EXIT
trap 'exit 130' TERM INT
export KDEWM=kwin_x11
export QT_QUICK_BACKEND=software
export KWIN_COMPOSE=N
# Avoid X11 synchronization features that may be missing on Xvfb.
export KWIN_X11_NO_SYNC=1
has_wm() {
    local wid
    wid=$(xprop -root _NET_SUPPORTING_WM_CHECK 2>/dev/null | grep -oE '0x[0-9a-fA-F]+' | tail -1)
    [ -n "$wid" ] && [ "$wid" != 0x0 ] && xprop -id "$wid" _NET_SUPPORTING_WM_CHECK 2>/dev/null | grep -Fq "$wid"
}
check_decoration() {
    local wid top
    xterm -T DDD-decoration-probe -geometry 20x3+20+20 -e sleep 25 >/dev/null 2>&1 &
    probe=$!
    for i in $(seq 1 20); do
        wid=$(xwininfo -root -tree 2>/dev/null | awk '/"DDD-decoration-probe"/ {print $1; exit}')
        if [ -n "$wid" ]; then
            top=$(xprop -id "$wid" _NET_FRAME_EXTENTS 2>/dev/null | awk -F '[=,]' 'NF>=5 {gsub(/[[:space:]]/,"",$4); print $4}')
            if [[ "$top" =~ ^[0-9]+$ ]] && [ "$top" -gt 0 ]; then
                kill "$probe" 2>/dev/null || true
                wait "$probe" 2>/dev/null || true
                probe=
                return 0
            fi
        fi
        sleep 0.4
    done
    kill "$probe" 2>/dev/null || true
    wait "$probe" 2>/dev/null || true
    probe=
    return 1
}
start_wm() {
    kwin_x11 --replace > "$DDD_SESSION_DIR/kwin.log" 2>&1 &
    wm=$!
    for i in $(seq 1 25); do
        has_wm && return 0
        kill -0 "$wm" 2>/dev/null || return 1
        sleep 0.4
    done
    return 1
}
if ! start_wm || ! check_decoration; then
    echo "[Plasma] KWin ou Breeze non opérationnel ; journal :"
    cat "$DDD_SESSION_DIR/kwin.log" || true
    if [ -n "$wm" ]; then
        kill -TERM "$wm" 2>/dev/null || true
        wait "$wm" 2>/dev/null || true
        wm=
    fi
    # Retry after reinstalling only if the package is damaged/missing.
    echo "[Plasma] Nouvelle tentative KWin."
    if ! start_wm || ! check_decoration; then
        echo "[Plasma] Échec des décorations natives. Journal KWin :"
        cat "$DDD_SESSION_DIR/kwin.log" || true
        exit 1
    fi
fi
echo "[Plasma] Décorations de fenêtres vérifiées (_NET_FRAME_EXTENTS)."
startplasma-x11 > "$DDD_SESSION_DIR/plasma.log" 2>&1 &
plasma=$!
# Plasma may replace the prestarted KWin; confirm decorations after startup.
for i in $(seq 1 15); do
    kill -0 "$plasma" 2>/dev/null || exit 1
    if xprop -root _NET_CLIENT_LIST 2>/dev/null | grep -Eq '0x[1-9a-fA-F][0-9a-fA-F]*'; then break; fi
    sleep 0.5
done
if ! has_wm || ! check_decoration; then
    echo "[Plasma] Restauration de KWin après démarrage Plasma."
    start_wm && check_decoration || {
        cat "$DDD_SESSION_DIR/kwin.log" || true
        exit 1
    }
fi
# Resize the existing bottom panel without deleting its widgets.
if [ ! -e "$HOME/.config/.ddd-panel-v1" ]; then
    if qdbus org.kde.plasmashell /PlasmaShell org.kde.PlasmaShell.evaluateScript 'var ps=panels(); for(var i=0;i<ps.length;i++){if(ps[i].location=="bottom"){ps[i].height=48;}}' >/dev/null 2>&1; then
        touch "$HOME/.config/.ddd-panel-v1"
    fi
fi
python3 /root/sdl-input.py "$DDD_SESSION_DIR" > "$DDD_SESSION_DIR/input.log" 2>&1 &
input=$!
/usr/local/bin/ddd-probe > "$DDD_SESSION_DIR/runtime-probe.log" 2>&1 &
# Notifications requested by Android; send via the desktop's own D-Bus session.
(
    while [ ! -e "$DDD_SESSION_DIR/stop.request" ]; do
        if [ -f "$DDD_SESSION_DIR/notice.request" ]; then
            {
                IFS= read -r code
                IFS= read -r label
            } < "$DDD_SESSION_DIR/notice.request"
            if [[ "$code" =~ ^[0-9]+$ ]]; then
                body="$label disponible. Lance ddd-update dans Konsole."
                sent=0
                if command -v gdbus >/dev/null && timeout 3 gdbus call --session --dest org.freedesktop.Notifications --object-path /org/freedesktop/Notifications --method org.freedesktop.Notifications.Notify Ddd 0 system-software-update "Nouvelle version Ddd" "$body" '[]' '{}' 10000 >/dev/null 2>&1; then
                    sent=1
                elif command -v notify-send >/dev/null && timeout 3 notify-send -a Ddd -i system-software-update "Nouvelle version Ddd" "$body"; then
                    sent=1
                fi
                if [ "$sent" = 1 ]; then
                    printf '%s\n' "$code" > "$DDD_SESSION_DIR/notice.ack"
                fi
            fi
            rm -f "$DDD_SESSION_DIR/notice.request"
        fi
        sleep 1
    done
) &
notice=$!
# Existing Ubuntu installations receive the apps once, without blocking the desktop.
if [ -x /usr/local/bin/ddd-install-apps ] && [ ! -e /var/lib/ddd/default-apps/auto-v1 ]; then
    (
        echo "[DDD] Installation automatique de Brave et Steam."
        /usr/local/bin/ddd-install-apps auto
        command -v kbuildsycoca5 >/dev/null && kbuildsycoca5 || true
    ) > /root/ddd-default-apps.log 2>&1 &
fi
wait -n "$plasma" "$input"
DDD_DESKTOP
PP=$!
# Explicit graceful shutdown request from Android.
(
    while [ ! -e "$FB/stop.request" ]; do sleep 0.25; done
) &
WP=$!
wait -n "$XP" "$PP" "$WP" || true
if [ ! -e "$FB/stop.request" ]; then
    echo "[SDL] Un composant de la session s'est arrêté."
    exit 1
fi
