#!/bin/bash
set -Eeuo pipefail
export HOME=/root USER=root DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8
export LC_ALL=C.UTF-8
export TMPDIR=/tmp
trap 'echo "[bootstrap] Échec ligne $LINENO (code $?)."; dpkg --audit || true' ERR

mkdir -p /tmp /var/tmp /run /etc/apt/apt.conf.d
chmod 1777 /tmp /var/tmp
printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d
chmod 755 /usr/sbin/policy-rc.d

# Use only the repositories matching this ARM64 root filesystem.
. /etc/os-release
if [ "$ID" != ubuntu ] || [ "$(dpkg --print-architecture)" != arm64 ]; then
    echo "[bootstrap] Rootfs Ubuntu ARM64 attendu."
    exit 1
fi
CODENAME="$VERSION_CODENAME"
case "$CODENAME" in
    jammy|noble|resolute) ;;
    *) echo "[bootstrap] Version Ubuntu non prévue : $CODENAME"; exit 1 ;;
esac
KEYRING=/usr/share/keyrings/ubuntu-archive-keyring.gpg
test -s "$KEYRING"
mkdir -p /etc/apt/ddd-sources.d
cat > /etc/apt/ddd-sources.list <<EOF
deb [arch=arm64 signed-by=$KEYRING] http://ports.ubuntu.com/ubuntu-ports/ $CODENAME main restricted universe multiverse
deb [arch=arm64 signed-by=$KEYRING] http://ports.ubuntu.com/ubuntu-ports/ $CODENAME-updates main restricted universe multiverse
deb [arch=arm64 signed-by=$KEYRING] http://ports.ubuntu.com/ubuntu-ports/ $CODENAME-security main restricted universe multiverse
EOF
cat > /etc/apt/apt.conf.d/99-ddd-proot <<'EOF'
Dir::Etc::sourcelist "/etc/apt/ddd-sources.list";
Dir::Etc::sourceparts "/etc/apt/ddd-sources.d";
Acquire::Retries "4";
APT::Update::Error-Mode "any";
APT::Sandbox::User "root";
APT::Get::Always-Include-Phased-Updates "true";
Dpkg::Options { "--force-confold"; };
EOF

echo "[bootstrap] Ubuntu $CODENAME / arm64 — dépôts officiels Ubuntu Ports."
# Refresh indexes before attempting to repair dependencies.
apt-get update
echo "[bootstrap] Réparation de dpkg et des dépendances APT..."
dpkg --configure -a || true
apt-get -y --no-remove --fix-broken install
dpkg --configure -a
apt-get check
echo "[bootstrap] Paquets en attente :"
apt-mark showhold
echo "[bootstrap] Vérification des versions APT :"
apt-cache policy libc6 libstdc++6 libfontenc1 libxaw7 plasma-workspace xvfb xauth python3 libx11-6 libxtst6

PACKAGES=(dbus dbus-x11 xvfb xauth python3 libx11-6 libxtst6 kde-plasma-desktop plasma-workspace x11-utils xterm)
echo "[bootstrap] Vérification du plan d'installation..."
if ! apt-get -s --no-remove --no-install-recommends install "${PACKAGES[@]}"; then
    echo "[bootstrap] Résolution détaillée des conflits :"
    apt-get -s -o Debug::pkgProblemResolver=yes --no-remove --no-install-recommends install "${PACKAGES[@]}" || true
    echo "[bootstrap] Impossible de résoudre les dépendances sans retirer de paquets. Voir les conflits ci-dessus."
    exit 100
fi
echo "[bootstrap] Installation de KDE Plasma et Xvfb..."
apt-get -y --no-remove --no-install-recommends install "${PACKAGES[@]}"
dpkg --configure -a
apt-get check
command -v startplasma-x11
command -v Xvfb
command -v python3
mkdir -p /tmp/xdg
chmod 700 /tmp/xdg
apt-get clean
echo "[bootstrap] Terminé. Vous pouvez démarrer Plasma."
