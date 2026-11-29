#!/bin/bash
set -u
echo "=== DDD runtime probe $(date -Iseconds) ==="
echo "Linux: $(uname -m); glibc: $(getconf GNU_LIBC_VERSION)"
echo "Android SDK: ${DDD_ANDROID_SDK:-unknown}"
python3 /usr/local/lib/ddd/shm-probe.py; echo "shm_exit=$?"
echo "=== Runtime provision ==="
if [[ -f /vendor/lib64/hw/vulkan.samsung.so && ! -s /opt/ddd-runtime/hybris/icd.json ]]; then
    timeout -k 5 240 ddd-runtime install vulkan; echo "vulkan_install_exit=$?"
fi
if [[ ! -x /opt/ddd-runtime/fex-fex-2610-r5/usr/local/bin/FEX ]]; then
    timeout -k 5 300 ddd-runtime install fex; echo "fex_install_exit=$?"
fi
echo "=== Vulkan ==="
timeout -k 2 15 ddd-runtime vulkan-probe
echo "vulkan_exit=$?"
timeout -k 2 25 ddd-runtime vulkan-device-probe
echo "vulkan_device_exit=$?"
echo "=== GPU profiles ==="
/usr/local/bin/ddd-gpu test
echo "gpu_profiles_exit=$?"
echo "=== FEX ==="
prefix=/opt/ddd-runtime/fex-fex-2610-r5/usr/local
if [[ -x "$prefix/bin/FEX" ]]; then
    export LD_LIBRARY_PATH="$prefix/lib" PATH="$prefix/bin:$PATH"
    for bin in FEX FEXServer; do /lib/ld-linux-aarch64.so.1 --list "$prefix/bin/$bin"; done
    scratch=$(mktemp -d /tmp/ddd-fex-probe.XXXXXX)
    mkdir -p "$scratch/bin"
    cp /usr/local/lib/ddd/fex-probe-x86_64 "$scratch/bin/probe"
    export FEX_ROOTFS="$scratch"
    unset LD_LIBRARY_PATH
    timeout -k 2 20 ddd-runtime fex-exec "$scratch/bin/probe"
    rc=$?
    echo "fex_static_exit=$rc"
    if [[ ! -s /usr/local/lib/ddd/fex-dynamic-probe.tar.gz ]]; then
        echo "fex_dynamic_exit=skipped_missing_optional_asset"
    elif tar -xzf /usr/local/lib/ddd/fex-dynamic-probe.tar.gz -C "$scratch"; then
        timeout -k 2 30 ddd-runtime fex-exec "$scratch/bin/dynamic-probe"
        echo "fex_dynamic_exit=$?"
    else
        echo "fex_dynamic_exit=archive_error"
    fi
    rm -rf "$scratch"
    echo "FEX probes are smoke tests; full x86 rootfs and Wine/Proton workload still required."
else
    echo "FEX absent"
fi
echo "=== END ==="
