#!/bin/bash
set -u
mkdir -p "$HOME/.local/share/applications" "$HOME/.config"
# Replace upstream Steam launcher with the existing Ddd native ARM64 entry point.
# A local desktop entry takes precedence without editing upstream package files.
for name in steamdeck-steam.desktop steam.desktop; do
    cat > "$HOME/.local/share/applications/$name" <<'EOF'
[Desktop Entry]
Type=Application
Name=Steam
Comment=Steam ARM64 — Ddd
Exec=/usr/local/bin/ddd-steam
Icon=steam
Terminal=true
Categories=Game;
EOF
done
if [ ! -e /usr/local/bin/steamdeck-steam ]; then
    ln -s /usr/local/bin/ddd-steam /usr/local/bin/steamdeck-steam || true
fi
if [ -d "$HOME/Desktop" ]; then
    for entry in "$HOME/Desktop/steam.desktop" "$HOME/Desktop/Steam.desktop"; do
        if [ -f "$entry" ]; then
            cp -n "$entry" "$entry.ddd-backup" || true
            cp "$HOME/.local/share/applications/steam.desktop" "$entry"
            chmod +x "$entry"
        fi
    done
fi
# KDE 6 may use the prefixed application menu rather than applications.menu.
if [ ! -e /etc/xdg/menus/applications.menu ] && [ -f /etc/xdg/menus/plasma-applications.menu ]; then
    ln -s plasma-applications.menu /etc/xdg/menus/applications.menu || true
fi
echo "Steam launcher: $(readlink -f /usr/local/bin/steamdeck-steam 2>/dev/null || true)"
echo "Application menus:"
ls /etc/xdg/menus/ 2>/dev/null || true
