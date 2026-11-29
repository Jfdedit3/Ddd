#!/bin/bash
# Native Steam ARM64 launcher. Repair only missing files and dependencies.
set -Eeo pipefail
ROOT="$HOME/.local/share/Steam"
CLIENT="$ROOT/steamrtarm64"
LOG="$HOME/ddd-steam-launch.log"
mkdir -p "$ROOT/package"
echo "[DDD Steam] $(date -Iseconds)" | tee "$LOG"
if [ ! -x "$CLIENT/steam" ] || [ ! -s "$CLIENT/steamui.so" ]; then
    echo "[DDD Steam] Client incomplet : récupération des composants ARM64."
    python3 /usr/local/lib/ddd/steam-arm64-install.py
fi
test -s "$CLIENT/steamui.so" || { echo "steamui.so absent après réparation"; exit 1; }
# Restore the Steam data link before entering the client, including older installs.
# Never delete or overwrite a user's real Steam directory or an existing valid link.
mkdir -p "$HOME/.steam"
DATA_LINK="$HOME/.steam/steam"
if [ -L "$DATA_LINK" ] && [ ! -e "$DATA_LINK" ]; then
    mv -T "$DATA_LINK" "$DATA_LINK.ddd-broken-$(date +%s)"
fi
if [ ! -e "$DATA_LINK" ] && [ ! -L "$DATA_LINK" ]; then
    ln -s "$ROOT" "$DATA_LINK"
fi
if [ ! -d "$DATA_LINK" ] || [ "$(realpath "$DATA_LINK")" != "$(realpath "$ROOT")" ]; then
    echo "[DDD Steam] Le chemin $DATA_LINK ne pointe pas vers le client Ddd; données existantes préservées." | tee -a "$LOG"
    exit 1
fi
echo "[DDD Steam] Data link PASS: $(realpath "$DATA_LINK")" | tee -a "$LOG"
export LD_LIBRARY_PATH="$CLIENT:$CLIENT/panorama:$ROOT/linuxarm64${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
export LIBGL_ALWAYS_SOFTWARE=1 XDG_SESSION_TYPE=x11
export STEAM_RUNTIME=1
export STEAM_STEAMRT_RECURSION_GUARD=1
# Check ELF dependencies without guessing from the generic Steam dialog.
dependencies() {
    for name in steam steamui.so steamclient.so vgui2_s.so steamwebhelper libcef.so; do
        [ ! -f "$CLIENT/$name" ] || ldd "$CLIENT/$name" 2>&1 || true
    done
}
missing=$(dependencies | awk '/=> not found/ {print $1}' | sort -u)
packages=()
while IFS= read -r lib; do
    case "$lib" in
        libSDL2-2.0.so.0) packages+=(libsdl2-2.0-0);;
        libgtk-x11-2.0.so.0|libgdk-x11-2.0.so.0) packages+=(libgtk2.0-0);;
        libnm.so.0) packages+=(libnm0);;
        libgudev-1.0.so.0) packages+=(libgudev-1.0-0);;
        libcups.so.2) packages+=(libcups2);;
        libibus-1.0.so.5) packages+=(libibus-1.0-5);;
        libXtst.so.6) packages+=(libxtst6);;
        libxcb-glx.so.0) packages+=(libxcb-glx0);;
        libxcb-randr.so.0) packages+=(libxcb-randr0);;
        libxcb-render.so.0) packages+=(libxcb-render0);;
        libxshmfence.so.1) packages+=(libxshmfence1);;
        libX11-xcb.so.1) packages+=(libx11-xcb1);;
        libxcb-dri3.so.0) packages+=(libxcb-dri3-0);;
        libxcb-present.so.0) packages+=(libxcb-present0);;
        libxcb-sync.so.1) packages+=(libxcb-sync1);;
        libxcb-shm.so.0) packages+=(libxcb-shm0);;
        libxcb-xfixes.so.0) packages+=(libxcb-xfixes0);;
        libXrender.so.1) packages+=(libxrender1);;
        libXext.so.6) packages+=(libxext6);;
        libXxf86vm.so.1) packages+=(libxxf86vm1);;
        libXpm.so.4) packages+=(libxpm4);;
        libXss.so.1) packages+=(libxss1);;
        libopenal.so.1) packages+=(libopenal1);;
        libdbus-1.so.3) packages+=(libdbus-1-3);;
        libudev.so.1) packages+=(libudev1);;
        libusb-1.0.so.0) packages+=(libusb-1.0-0);;
        libvulkan.so.1) packages+=(libvulkan1);;
        libva.so.2) packages+=(libva2);;
        libva-drm.so.2) packages+=(libva-drm2);;
        libva-x11.so.2) packages+=(libva-x11-2);;
        libvdpau.so.1) packages+=(libvdpau1);;
        libpipewire-0.3.so.0) packages+=(libpipewire-0.3-0);;
        libcurl.so.4) packages+=(libcurl4);;
        libcurl-gnutls.so.4) packages+=(libcurl3-gnutls);;
        libgcrypt.so.20) packages+=(libgcrypt20);;
        libnss3.so|libnssutil3.so|libsmime3.so|libssl3.so) packages+=(libnss3);;
        libnspr4.so|libplc4.so|libplds4.so) packages+=(libnspr4);;
        libgobject-2.0.so.0|libglib-2.0.so.0|libgio-2.0.so.0) packages+=(libglib2.0-0);;
        libatk-1.0.so.0) packages+=(libatk1.0-0);;
        libatk-bridge-2.0.so.0) packages+=(libatk-bridge2.0-0);;
        libatspi.so.0) packages+=(libatspi2.0-0);;
        libpango-1.0.so.0) packages+=(libpango-1.0-0);;
        libpangocairo-1.0.so.0) packages+=(libpangocairo-1.0-0);;
        libcairo.so.2) packages+=(libcairo2);;
        libfontconfig.so.1) packages+=(libfontconfig1);;
        libfreetype.so.6) packages+=(libfreetype6);;
        libjpeg.so.8) packages+=(libjpeg-turbo8);;
        libpng16.so.16) packages+=(libpng16-16);;
        libz.so.1) packages+=(zlib1g);;
        libbz2.so.1.0) packages+=(libbz2-1.0);;
        liblzma.so.5) packages+=(liblzma5);;
        libstdc++.so.6) packages+=(libstdc++6);;
        libgcc_s.so.1) packages+=(libgcc-s1);;
        "") ;;
        *) echo "[DDD Steam] Bibliothèque non résolue : $lib";;
    esac
done <<< "$missing"
if ! locale -a 2>/dev/null | grep -qi '^en_US\.utf8$'; then
    packages+=(locales)
fi
if ! command -v lsof >/dev/null; then packages+=(lsof); fi
if ! command -v lspci >/dev/null; then packages+=(pciutils); fi
if ! dpkg-query -W -f='${Status}' libvulkan1 2>/dev/null | grep -qx "install ok installed"; then packages+=(libvulkan1); fi
if [ "${#packages[@]}" -gt 0 ]; then
    echo "[DDD Steam] Installation des dépendances : ${packages[*]}"
    # Do not pass Steam's libraries into system tools.
    env -u LD_LIBRARY_PATH apt-get update
    env -u LD_LIBRARY_PATH DEBIAN_FRONTEND=noninteractive apt-get -y --no-remove --no-install-recommends install "${packages[@]}"
fi
if command -v locale-gen >/dev/null && ! locale -a | grep -qi '^en_US\.utf8$'; then
    env -u LD_LIBRARY_PATH locale-gen en_US.UTF-8 || true
fi
if locale -a | grep -qi '^en_US\.utf8$'; then export LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8; fi
dependencies >> "$LOG"
# Actually dlopen the UI library to report the dynamic loader's error.
if ! python3 - "$CLIENT/steamui.so" <<'PY' 2>>"$LOG"
import ctypes, sys
try:
    ctypes.CDLL(sys.argv[1], mode=ctypes.RTLD_LOCAL)
except OSError as e:
    print("steamui.so: " + str(e), file=sys.stderr)
    raise SystemExit(1)
PY
then
    echo "[DDD Steam] Le test de chargement a échoué. Détails : $LOG"
    grep "^steamui.so:" "$LOG" | tail -1 || true
fi
CHANNEL=$(cat "$ROOT/package/ddd-channel" 2>/dev/null || echo steamdeck_stable)
# Keep the current working directory at the native client for relative dlopen.
cd "$CLIENT"
# Like DroidDeck, keep the selected channel consistent and clear only stale
# Chromium singleton entries when no Steam client is running.
printf '%s\n' "$CHANNEL" > "$ROOT/package/beta"
if ! pgrep -x steam >/dev/null && ! pgrep -x steamwebhelper >/dev/null; then
    for lock in SingletonLock SingletonSocket SingletonCookie; do
        rm -f "$ROOT/config/htmlcache/$lock"
    done
fi
if ! env -u LD_LIBRARY_PATH python3 /usr/local/lib/ddd/shm-probe.py >> "$LOG" 2>&1; then
    echo "[DDD Steam] Échec mémoire partagée : voir $LOG" | tee -a "$LOG"
    exit 1
fi
echo "[DDD Steam] POSIX shm validé." | tee -a "$LOG"
if timeout -k 2 15 env -u LD_LIBRARY_PATH ddd-runtime vulkan-probe >> "$LOG" 2>&1; then
    echo "[DDD Steam] Vulkan matériel détecté." | tee -a "$LOG"
    GPU_RUN=(ddd-runtime vulkan)
else
    echo "[DDD Steam] Vulkan matériel non disponible, lancement sans ICD forcé." | tee -a "$LOG"
    GPU_RUN=()
fi
# The native client tries to resolve XRRGetOutputInfo through a global lookup.
# Expose the actual system library; no synthetic display information.
XRANDR=/usr/lib/aarch64-linux-gnu/libXrandr.so.2
if [ -r "$XRANDR" ]; then
    if timeout -k 2 8 env -u LD_LIBRARY_PATH python3 /usr/local/bin/ddd-xrandr-probe >> "$LOG" 2>&1; then
        echo "[DDD Steam] XRandR real output PASS" | tee -a "$LOG"
        # Some clients look for an unversioned SONAME. Keep the alias private.
        COMPAT="$HOME/.local/state/ddd/steam-libs"
        mkdir -p "$COMPAT"
        ln -sfn "$XRANDR" "$COMPAT/libXrandr.so"
        export LD_LIBRARY_PATH="$COMPAT:$LD_LIBRARY_PATH"
        XRANDR_PRELOAD="$XRANDR:"
    else
        echo "[DDD Steam] XRandR test failed; see diagnostics." | tee -a "$LOG"
        XRANDR_PRELOAD=
    fi
else
    XRANDR_PRELOAD=
fi
# Keep a real directory for dumps, without deleting existing dumps or following symlinks.
if [ ! -e /tmp/dumps ] && [ ! -L /tmp/dumps ]; then mkdir -m 700 /tmp/dumps || true; fi
if [ -d /tmp/dumps ] && [ ! -L /tmp/dumps ]; then chmod 700 /tmp/dumps || true; fi
PRELOAD=/usr/local/lib/ddd/libddd-webhelper.so
if [ ! -s "$PRELOAD" ]; then
    echo "[DDD Steam] Bibliothèque de compatibilité webhelper absente." | tee -a "$LOG"
    exit 1
fi
# Enable loader diagnostics on request, without tracing or changing Steam files.
if [ "${1:-}" = --diagnostic ]; then
    shift
    export LD_DEBUG=libs,versions
    export LD_DEBUG_OUTPUT="$HOME/ddd-steam-loader"
fi
set +e
export SDL_VIDEO_X11_DGAMOUSE=0
args=(-nobigpicture -clientbeta "$CHANNEL" -no-cef-sandbox -cef-ozone-platform=x11 -cef-disable-gpu -cef-disable-gpu-compositing)
echo "[DDD Steam] Launch mode: native desktop, software CEF" | tee -a "$LOG"
"${GPU_RUN[@]}" env LIBGL_ALWAYS_SOFTWARE=1 LD_PRELOAD="$XRANDR_PRELOAD$PRELOAD${LD_PRELOAD:+:$LD_PRELOAD}" "$CLIENT/steam" "${args[@]}" "$@" 2>&1 | tee -a "$LOG"
rc=${PIPESTATUS[0]}
echo "[DDD Steam] Client exit=$rc" | tee -a "$LOG"
if [ "$rc" = 139 ] && ! pgrep -x steam >/dev/null && ! pgrep -x steamwebhelper >/dev/null; then
    # Isolate the hardware ICD and custom webhelper preload from the client UI.
    # Do not change the system Vulkan configuration or a user's game settings.
    shopt -s nullglob
    software_icds=(/usr/share/vulkan/icd.d/lvp_icd*.json /etc/vulkan/icd.d/lvp_icd*.json)
    if [ "${#software_icds[@]}" -gt 0 ]; then
        icd=${software_icds[0]}
        echo "[DDD Steam] Retry after SIGSEGV: Mesa lavapipe UI, stock CEF arguments; ICD=$icd" | tee -a "$LOG"
        env -u VK_INSTANCE_LAYERS -u VK_LAYER_PATH -u DROIDDECK_HYBRIS_LAYERS \
            VK_ICD_FILENAMES="$icd" VK_DRIVER_FILES="$icd" \
            LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe MESA_VK_WSI_DEBUG=sw \
            LD_PRELOAD="${XRANDR_PRELOAD%:}" \
            "$CLIENT/steam" -nobigpicture -clientbeta "$CHANNEL" -no-cef-sandbox -cef-ozone-platform=x11 -cef-disable-gpu "$@" 2>&1 | tee -a "$LOG"
        rc=${PIPESTATUS[0]}
        echo "[DDD Steam] Software retry exit=$rc" | tee -a "$LOG"
    else
        echo "[DDD Steam] Software retry unavailable: lavapipe ICD missing" | tee -a "$LOG"
    fi
fi
exit "$rc"
