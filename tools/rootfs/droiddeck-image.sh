#!/bin/bash
set -Eeuo pipefail
TAG=rootfs-droiddeck-ubuntu-r1-rc6-x11-parts
NAME=ubuntu-plasma-arm64.tar.gz
if ASSETS=$(gh release view "$TAG" --json isDraft,assets 2>/dev/null) && python3 -c 'import json,sys; o=json.load(sys.stdin); names={a["name"] for a in o["assets"]}; sys.exit(0 if not o["isDraft"] and "parts.sha256" in names and any(n.startswith("ubuntu-plasma-arm64.tar.gz.part-") for n in names) else 1)' <<< "$ASSETS"; then
    echo "Existing multipart rootfs release: $TAG"
    exit 0
fi
test "$(uname -m)" = aarch64
sudo apt-get update -qq
sudo apt-get install -y zstd pigz
WORK=$(mktemp -d)
ROOT="$WORK/root"
mkdir "$ROOT"
trap 'sudo umount "$ROOT/proc" 2>/dev/null || true; sudo umount -R "$ROOT/dev" 2>/dev/null || true; sudo rm -rf "$WORK"' EXIT
BASE=https://github.com/Droid-Deck/DroidDeck-Components/releases/download/ubuntu-r1-rc6
curl -fL --retry 4 "$BASE/ubuntu-r1-rc6.tar.zst" -o "$WORK/base.zst"
echo "5da0e09deb17251b8e3429a4f92b1e3a0db082ffeddea11535e0e63e0a23ca25  $WORK/base.zst" | sha256sum -c -
sudo tar --zstd --numeric-owner -xf "$WORK/base.zst" -C "$ROOT"
# Pin the exact published desktop asset independently of the runtime's internal tag.
HASH=ba57cb2246daefdbcc34ddfc2d579879d08ccae2b3b58deb1a70b0efbc3a2829
echo "Desktop archive: official ubuntu-r1-rc6 (SHA-256 $HASH)"
sudo cat "$ROOT/usr/share/droiddeck/desktop-pack.json" || true
curl -fL --retry 4 "$BASE/ubuntu-r1-rc6-desktop.tar.zst" -o "$WORK/desktop.zst"
echo "$HASH  $WORK/desktop.zst" | sha256sum -c -
sudo tar --zstd --numeric-owner --overwrite -xf "$WORK/desktop.zst" -C "$ROOT"
sudo python3 - "$ROOT" <<'PY'
import gzip, pathlib, sys
root=pathlib.Path(sys.argv[1]).resolve()
manifest=root/'usr/share/droiddeck/desktop/files.tsv.gz'
removed=[]
with gzip.open(manifest,'rt') as f:
    for line in f:
        kind,typ,size,hash_,name=line.rstrip('\n').split('\t',4)
        if kind!='R': continue
        p=root/name
        if not p.parent.resolve().is_relative_to(root): raise ValueError(name)
        removed.append(p)
for p in sorted(removed,key=lambda p:len(p.parts),reverse=True):
    if p.is_symlink() or p.is_file(): p.unlink()
    elif p.is_dir(): p.rmdir()
PY
rm "$WORK/base.zst" "$WORK/desktop.zst"
# Official desktop is Wayland-first. Add only the X11 bridge required by the restored Ddd frontend.
sudo mkdir -p "$ROOT/proc" "$ROOT/dev" "$ROOT/tmp"
sudo mount -t proc proc "$ROOT/proc"
sudo mount --rbind /dev "$ROOT/dev"
sudo mount --make-rslave "$ROOT/dev"
sudo rm -f "$ROOT/etc/resolv.conf"
sudo cp /etc/resolv.conf "$ROOT/etc/resolv.conf"
printf '#!/bin/sh\nexit 101\n' | sudo tee "$ROOT/usr/sbin/policy-rc.d" >/dev/null
sudo chmod 755 "$ROOT/usr/sbin/policy-rc.d"
sudo chroot "$ROOT" /usr/bin/env -i HOME=/root PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive /bin/bash -euxc '
  apt-get update
  apt-get install -y --no-remove --no-install-recommends plasma-session-x11 kwin-x11 xvfb xauth x11-utils x11-xserver-utils xterm libxtst6 dbus-x11 python3
  apt-get check
  for bin in startplasma-x11 kwin_x11 kwriteconfig6 Xvfb xauth xdpyinfo xprop xwininfo python3 dbus-run-session; do command -v "$bin"; done
  python3 -c "import ctypes; ctypes.CDLL(\"libXtst.so.6\")"
  getconf GNU_LIBC_VERSION
  cat /etc/os-release
  apt-get clean
'
sudo umount -R "$ROOT/dev"
sudo umount "$ROOT/proc"
sudo rm -rf "$ROOT/var/lib/apt/lists/"* "$ROOT/var/cache/apt/archives/"*.deb
sudo rm -f "$ROOT/etc/resolv.conf"
# Preserve upstream files; only the compatibility packages above are added.
sudo tar --numeric-owner --hard-dereference --exclude='./proc/*' --exclude='./dev/*' --exclude='./sys/*' --exclude='./run/*' -C "$ROOT" -cf - . | pigz -1 | split -b 1024M -d -a 3 - "$WORK/$NAME.part-"
(cd "$WORK" && sha256sum "$NAME".part-* > parts.sha256 && sha256sum -c parts.sha256)
ls -lh "$WORK/$NAME".part-*
if ! gh release view "$TAG" >/dev/null 2>&1; then
    gh release create "$TAG" --target "$GITHUB_SHA" --draft --title "Official DroidDeck Ubuntu rc6 + X11 bridge" --notes "Verified official base and Plasma overlay; X11 compatibility packages for Ddd."
fi
gh release upload "$TAG" "$WORK/$NAME".part-* --clobber
gh release upload "$TAG" "$WORK/parts.sha256" --clobber
gh release edit "$TAG" --draft=false --latest=false
