#!/bin/bash
# Ddd experimental opt-in runtime. Upstream DroidDeck components, pinned releases.
set -Eeuo pipefail
base=/opt/ddd-runtime
fex_tag=fex-2610-r5
fex_sha=0fc1ca2ba13817ad70d1ea157119a75c9c02446b57d166e6d676cce0807c19c4
fex_url=https://github.com/Droid-Deck/DroidDeck-Components/releases/download/$fex_tag/fex.tzst
hybris_sha=f4f12c26ed21003c2c98a7cececd76c8a3b332d79ece9d1f963cf3b9e8943978
hybris_url=https://github.com/wallentx/DroidDeck/releases/download/v0.3.2-progress.20261011.3/hybris-runtime-f4f12c26.tzst
layer=/usr/local/lib/ddd/xclipse
fail(){ echo "DDD runtime: $*" >&2; exit 1; }
deps(){
    local p missing=()
    for p in curl zstd file; do command -v "$p" >/dev/null || missing+=("$p"); done
    if (("${#missing[@]}")); then
        apt-get update && apt-get install -y --no-remove "${missing[@]}"
    fi
}
download(){
    local url=$1 sha=$2 target=$3
    curl --fail --location --retry 3 --connect-timeout 20 --progress-bar "$url" -o "$target"
    echo "$sha  $target" | sha256sum -c -
}
install_fex(){
    deps
    mkdir -p "$base"
    local stage
    stage=$(mktemp -d "$base/.fex.XXXXXX")
    trap 'rm -rf -- "$stage"' RETURN
    download "$fex_url" "$fex_sha" "$stage/archive"
    mkdir "$stage/tree"
    tar --zstd -xf "$stage/archive" -C "$stage/tree"
    local prefix="$stage/tree/usr/local"
    test -x "$prefix/bin/FEX" && test -x "$prefix/bin/FEXServer" || fail "Archive FEX inattendue"
    local b
    for b in FEX FEXServer; do
        if ! LD_LIBRARY_PATH="$prefix/lib" /lib/ld-linux-aarch64.so.1 --list "$prefix/bin/$b"; then
            rm -rf "$stage"
            fail "FEX incompatible avec les bibliothèques du système Ubuntu. Un runtime ARM64 plus récent est nécessaire."
        fi
    done
    test ! -e "$base/fex-$fex_tag" || fail "Ce runtime est déjà installé"
    mv "$stage/tree" "$base/fex-$fex_tag"
    rm -rf "$stage"
    trap - RETURN
    echo "FEX installé. Utilise ddd-runtime fex /chemin/rootfs-x86_64 /chemin/programme."
}
install_vulkan(){
    deps
    mkdir -p "$base"
    local stage
    stage=$(mktemp -d "$base/.vulkan.XXXXXX")
    trap 'rm -rf -- "$stage"' RETURN
    download "$hybris_url" "$hybris_sha" "$stage/archive"
    mkdir "$stage/tree"
    tar --zstd -xf "$stage/archive" -C "$stage/tree"
    local lib="$stage/tree/lib/libhybris-vulkan-icd.so.0"
    test -s "$lib" && test -s "$stage/tree/lib/libhybris/linker/q.so" || fail "Archive libhybris inattendue"
    LD_LIBRARY_PATH="$stage/tree/lib" /lib/ld-linux-aarch64.so.1 --list "$lib" || fail "Libhybris incompatible avec ce système"
    test -s "$layer/libVkLayer_droiddeck_xclipse.so" || fail "Couche Xclipse absente"
    test ! -e "$base/hybris" || fail "Libhybris déjà installé"
    mv "$stage/tree" "$base/hybris"
    rm -rf "$stage"
    trap - RETURN
    printf '{"file_format_version":"1.0.0","ICD":{"library_path":"%s/lib/libhybris-vulkan-icd.so.0","api_version":"1.3.0"}}\n' "$base/hybris" > "$base/hybris/icd.json"
    echo "Pont Vulkan installé. Test : ddd-runtime vulkan-info"
}
vulkan_env(){
    local dir="$base/hybris" node found=
    test -s "$dir/icd.json" || fail "Lance ddd-runtime install vulkan"
    test -f /vendor/lib64/hw/vulkan.samsung.so || fail "HAL Vulkan Samsung introuvable"
    test ! -e /dev/mali0 || fail "GPU Mali détecté, route Xclipse non applicable"
    for node in /dev/dri/renderD* $(printf "/dev/dri/renderD%s\n" $(seq 128 191)); do
        [[ -c "$node" && -r "$node" && -w "$node" ]] || continue
        if grep -qx 'DRIVER=sgpu' "/sys/class/drm/${node##*/}/device/uevent" 2>/dev/null || [[ "$(basename "$(readlink "/sys/class/drm/${node##*/}/device/driver" 2>/dev/null || true)")" == sgpu ]]; then
            found=$node; break
        fi
    done
    test -n "$found" || fail "Noeud DRM sgpu inaccessible à Ddd (permissions Android)"
    export HYBRIS_ANDROID_SDK_VERSION="${DDD_ANDROID_SDK:-$(/system/bin/getprop ro.build.version.sdk 2>/dev/null || true)}"
    [[ "$HYBRIS_ANDROID_SDK_VERSION" =~ ^[0-9]+$ ]] || fail "Version SDK Android inconnue"
    export HYBRIS_VULKAN_HAL=/vendor/lib64/hw/vulkan.samsung.so
    export HYBRIS_LINKER_DIR="$dir/lib/libhybris/linker"
    export HYBRIS_LD_LIBRARY_PATH=/system/lib64:/system_ext/lib64:/vendor/lib64/egl:/vendor/lib64/hw:/vendor/lib64
    export VK_ICD_FILENAMES="$dir/icd.json" VK_DRIVER_FILES="$dir/icd.json"
    export VK_LAYER_PATH="$dir/lib:$layer" VK_INSTANCE_LAYERS=VK_LAYER_DROIDDECK_xclipse
    export LD_LIBRARY_PATH="$dir/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    export DROIDDECK_HYBRIS_LAYERS="$dir/lib"
    export VK_LOADER_DEBUG="${VK_LOADER_DEBUG:-error,warn}"
    unset LIBGL_ALWAYS_SOFTWARE
}
# Preserve terminal semantics for arbitrary applications; record installer/probe output only.
mkdir -p /root/.local/state/ddd
runtime_log=/root/.local/state/ddd/runtime.log
if [[ -f "$runtime_log" ]] && [[ $(stat -c%s "$runtime_log") -gt 2097152 ]]; then
    mv -f "$runtime_log" "$runtime_log.1"
fi
printf '[%s] runtime action: %s\n' "$(date -Iseconds)" "${1:-help}" >> "$runtime_log"
case "${1:-help}" in
    install|vulkan-info)
        exec > >(tee -a "$runtime_log") 2>&1
        ;;
esac
trap 'rc=$?; printf "[%s] runtime exit: %s\n" "$(date -Iseconds)" "$rc" >> "$runtime_log"' EXIT
case "${1:-help}" in
    install)
        case "${2:-}" in fex) install_fex;; vulkan) install_vulkan;; *) fail "install fex|vulkan";; esac;;
    fex)
        shift
        [[ $# -ge 2 ]] || fail "fex ROOTFS_X86_64 PROGRAMME [ARGS]"
        root=$(realpath "$1"); shift
        prefix="$base/fex-$fex_tag/usr/local"
        test -x "$prefix/bin/FEX" || fail "Lance ddd-runtime install fex"
        test -d "$root" && test -e "$root/lib64/ld-linux-x86-64.so.2" || fail "Rootfs x86-64 extrait requis"
        export FEX_ROOTFS="$root"
        exec "$0" fex-exec "$@";;
    fex-exec)
        shift
        prefix="$base/fex-$fex_tag/usr/local"
        compat="$base/fex-host/usr/lib"
        if [[ -x "$compat/ld-linux-aarch64.so.1" ]]; then
            export PATH="$prefix/bin:$PATH"
            exec "$compat/ld-linux-aarch64.so.1" --library-path "$compat:$prefix/lib" "$prefix/bin/FEX" "$@"
        fi
        export PATH="$prefix/bin:$PATH" LD_LIBRARY_PATH="$prefix/lib"
        exec "$prefix/bin/FEX" "$@";;
    vulkan-probe)
        vulkan_env
        export VK_LOADER_DEBUG=all
        echo "ICD dependencies:"
        /lib/ld-linux-aarch64.so.1 --list "$base/hybris/lib/libhybris-vulkan-icd.so.0" || true
        echo "Testing Xclipse compatibility layer"
        if /usr/local/lib/ddd/vulkan-probe; then exit 0; fi
        echo "Retry without explicit Xclipse layer (diagnostic only)"
        env -u VK_INSTANCE_LAYERS /usr/local/lib/ddd/vulkan-probe || exit $?
        echo "Bare ICD works; compatibility layer failed. Not enabling automatically."
        exit 6;;
    vulkan-device-probe)
        vulkan_env
        exec /usr/local/lib/ddd/vulkan-probe --device;;
    vulkan-info)
        command -v vulkaninfo >/dev/null || { apt-get update && apt-get install -y --no-remove vulkan-tools; }
        vulkan_env; vulkaninfo --summary;;
    vulkan)
        shift; [[ $# -gt 0 ]] || fail "vulkan PROGRAMME [ARGS]"
        vulkan_env; exec "$@";;
    help|*)
        cat <<'EOF'
DDD Runtime experimental (DroidDeck)
  ddd-runtime install fex
  ddd-runtime fex ROOTFS_X86_64 PROGRAMME [ARGS]
  ddd-runtime install vulkan
  ddd-runtime vulkan-info
  ddd-runtime vulkan PROGRAMME [ARGS]
Ubuntu Plasma conserve son affichage Xvfb logiciel.
FEX requiert un rootfs x86-64 extrait et une glibc hote compatible.
Le pont Xclipse requiert l'accès Android au HAL et au DRM.
EOF
        ;;
esac
