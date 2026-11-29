#!/bin/bash
# Shared by native ARM64 CI and existing PRoot installations.
set -Eeuo pipefail
export HOME=/root DEBIAN_FRONTEND=noninteractive
MODE="${1:-existing}"
STATE=/var/lib/ddd/default-apps
mkdir -p "$STATE" /usr/local/bin /usr/share/applications
exec 9>"$STATE/install.lock"
flock -n 9 || { echo "[DDD] Installation déjà en cours."; exit 0; }
if [ "$MODE" = auto ] && [ -f "$STATE/auto-v1" ]; then exit 0; fi
[ "$MODE" != auto ] || touch "$STATE/auto-v1"
failed=0

install_brave() (
    set -Eeuo pipefail
    if ! command -v brave-browser >/dev/null 2>&1; then
        echo "[DDD] Installation de Brave ARM64..."
        apt-get update || exit 1
        apt-get -y --no-remove --no-install-recommends install curl ca-certificates || exit 1
        mkdir -p /usr/share/keyrings /etc/apt/ddd-sources.d
        curl -fsSL --retry 3 https://brave-browser-apt-release.s3.brave.com/brave-browser-archive-keyring.gpg -o /usr/share/keyrings/brave-browser-archive-keyring.gpg || exit 1
        cat > /etc/apt/ddd-sources.d/brave-browser-release.list <<'EOF'
deb [arch=arm64 signed-by=/usr/share/keyrings/brave-browser-archive-keyring.gpg] https://brave-browser-apt-release.s3.brave.com/ stable main
EOF
        apt-get update || exit 1
        apt-get -y --no-remove --no-install-recommends install brave-browser || exit 1
    fi
    cat > /usr/local/bin/ddd-brave <<'EOF'
#!/bin/bash
# Chromium cannot use its normal sandbox as root in Android PRoot.
# This reduces isolation; do not use for sensitive browsing.
exec /usr/bin/brave-browser --no-sandbox --disable-dev-shm-usage --disable-gpu --ozone-platform=x11 "$@"
EOF
    chmod 755 /usr/local/bin/ddd-brave
    # Override the standard menu entry, not browser data or preferences.
    mkdir -p /root/.local/share/applications
    cat > /root/.local/share/applications/brave-browser.desktop <<'EOF'
[Desktop Entry]
Name=Brave
GenericName=Web Browser
Exec=/usr/local/bin/ddd-brave %U
Icon=brave-browser
Type=Application
Terminal=false
Categories=Network;WebBrowser;
MimeType=text/html;x-scheme-handler/http;x-scheme-handler/https;
EOF
    touch "$STATE/brave"
    echo "[DDD] Brave installé."
)

install_steam() (
    set -Eeuo pipefail
    ROOT=/root/.local/share/Steam
    if [ ! -x "$ROOT/steamrtarm64/steam" ]; then
        echo "[DDD] Préparation du client Steam ARM64..."
        apt-get update || exit 1
        apt-get -y --no-remove --no-install-recommends install curl ca-certificates unzip libgl1 libegl1 libgl1-mesa-dri libasound2 libpulse0 libnss3 libxss1 libxtst6 libxrandr2 libxinerama1 libxcursor1 libxi6 libxcomposite1 libxdamage1 libxfixes3 libxkbcommon0 libxkbcommon-x11-0 libgtk-3-0 libgbm1 libdrm2 libudev1 libva2 libvulkan1 libibus-1.0-5 libcurl4 libatomic1 || exit 1
        python3 /usr/local/lib/ddd/steam-arm64-install.py || exit 1
    fi
    mkdir -p /root/.steam "$ROOT/package"
    if [ ! -e /root/.steam/root ] && [ ! -L /root/.steam/root ]; then ln -s "$ROOT" /root/.steam/root; fi
    if [ ! -e /root/.steam/steam ] && [ ! -L /root/.steam/steam ]; then ln -s "$ROOT" /root/.steam/steam; fi
    if [ ! -e /root/.steam/binarm64 ] && [ ! -L /root/.steam/binarm64 ]; then ln -s "$ROOT/steamrtarm64" /root/.steam/binarm64; fi
    if [ ! -x /usr/local/bin/ddd-steam ]; then
    cat > /usr/local/bin/ddd-steam <<'EOF'
#!/bin/bash
set -e
ROOT="$HOME/.local/share/Steam"
if [ ! -x "$ROOT/steamrtarm64/steam" ]; then
    echo "Steam ARM64 non installé. Lance ddd-install-apps dans Konsole."
    exit 1
fi
CHANNEL=$(cat "$ROOT/package/ddd-channel" 2>/dev/null || echo steamdeck_stable)
export STEAM_RUNTIME=1 STEAM_STEAMRT_RECURSION_GUARD=1
export LD_LIBRARY_PATH="$ROOT/steamrtarm64:$ROOT/steamrtarm64/panorama${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
export LIBGL_ALWAYS_SOFTWARE=1
cd "$ROOT"
exec "$ROOT/steamrtarm64/steam" -clientbeta "$CHANNEL" -no-cef-sandbox -cef-ozone-platform=x11 -cef-disable-gpu "$@"
EOF
    chmod 755 /usr/local/bin/ddd-steam
    fi
    cat > /usr/share/applications/ddd-steam.desktop <<'EOF'
[Desktop Entry]
Name=Steam
Comment=Steam ARM64 (experimental)
Exec=/usr/local/bin/ddd-steam %U
Icon=applications-games
Type=Application
Terminal=false
Categories=Game;
MimeType=x-scheme-handler/steam;
EOF
    touch "$STATE/steam"
    echo "[DDD] Client Steam ARM64 installé."
)

# Do not modify user profiles, Steam libraries or reinstall an already present client.
if [ ! -f "$STATE/brave" ] || ! command -v brave-browser >/dev/null; then
    install_brave || { echo "[DDD] Brave : échec, relancer ddd-install-apps."; failed=1; }
fi
if [ ! -f "$STATE/steam" ] || [ ! -x /root/.local/share/Steam/steamrtarm64/steam ]; then
    install_steam || { echo "[DDD] Steam : échec, relancer ddd-install-apps."; failed=1; }
fi
if [ "$failed" = 0 ]; then
    touch "$STATE/auto-v1"
    echo "[DDD] Applications par défaut prêtes."
fi
if [ "$MODE" = ci ]; then apt-get clean; fi
exit "$failed"
