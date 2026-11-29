# Ubuntu Plasma — Android ARM64

Ubuntu 22.04 rootfs and KDE Plasma run without root via PRoot. Version 1.4 replaces the old remote-display protocol with native SDL2 rendering.

- Xvfb writes a local XWD framebuffer file; the Android SDL2 activity maps it read-only and renders a streaming texture.
- Local authenticated input bridge uses XTest for mouse and keyboard; no image data is sent over sockets.
- SDL2 is built from the pinned upstream 2.30.12 source in CI. No external viewer is required.
- Plasma applications use X11 and software rendering; direct guest GPU acceleration is not implemented.
- On upgrade, the existing rootfs is retained and the Install button installs the new Xvfb components.
- GitHub Actions supports persistent signing via the four ANDROID_KEYSTORE secrets; without them builds use debug signing.

Build via GitHub Actions. For local builds, supply SDL source under app/src/main/vendor/SDL and Android NDK 26.3.11579264 / CMake 3.22.1.

## Fast installation (1.5)
The separate Build Ubuntu Plasma rootfs workflow builds a native ARM64 Ubuntu 22.04 image with KDE Plasma and Xvfb already installed, then publishes a versioned GitHub release. Android downloads a gzip archive with resume and SHA-256 verification and extracts it; APT is not invoked on the phone. An existing unfinished rootfs is moved to a backup directory rather than deleted. The APK and rootfs workflows are independent. The rootfs release must be available before a fresh installation.

## Default applications (1.8)
Fresh installations use rootfs-sdl-jammy-v2 with Brave ARM64 and the experimental native Steam ARM64 client. Existing installations keep their data and install only missing apps once in the background at desktop start. See /root/ddd-default-apps.log; retry with ddd-install-apps. Brave's PRoot launcher disables Chromium sandboxing, which reduces security. Steam's ARM64 client is not officially supported on Android PRoot; game emulation and GPU passthrough are not included.


## 1.11 — experimental DroidDeck runtime
In Konsole, run `ddd-runtime help`. `ddd-runtime install vulkan` downloads the SHA-256-pinned libhybris bridge; `ddd-runtime vulkan-info` tests the Samsung driver. `ddd-runtime install fex` downloads DroidDeck's pinned FEX build, checking host libraries before activation; `ddd-runtime fex ROOTFS_X86_64 PROGRAM [ARGS]` requires an extracted x86-64 rootfs. FEX/host ABI and Xclipse DRM access must be validated on the phone. Xvfb/SDL remains software-rendered; this is not a Wayland port, and x86 GPU thunks are not integrated yet. Upstream source and license: https://github.com/Droid-Deck/DroidDeck/tree/2365b77d42d971a04df713c0a9e924f1dee8df1b . FEX source: https://github.com/FEX-Emu/FEX .


## 1.12 — diagnostic ZIP
Use **Exporter les logs (ZIP)** in the Android console or **⋮ → Logs ZIP** in the SDL desktop. The archive contains bounded, redacted app/PRoot logs, app-only logcat (when available), recent KDE/Xvfb/input logs, selected Steam logs, runtime installer/probe output, GPU feature and device/runtime metadata, and recent app exit reasons on Android 11+. No rootfs, credentials, screenshots or general device logcat are collected. Redaction is best-effort: review before sharing. The Android share sheet opens locally; nothing is uploaded automatically.


## 1.13 — background Ubuntu session
A user-started Android foreground service owns PRoot/Plasma independently of the activity. Home, switching apps, and closing the desktop viewer no longer intentionally stop Ubuntu. The persistent notification opens Ddd and provides an explicit stop action. A partial wake lock is held only during the session and released when stopped. Android/Samsung can still kill the app under resource pressure, force-stop or restrictive background policies; no automatic restart occurs after a process kill.


## 1.14 — Ddd Store and PC keyboard
Ddd Store uses configured APT repositories on ARM64, with curated applications, package search, install/remove, and live logs. First launch installs python3-tk if needed. The SDL menu offers separate Android and PC keyboards, including AZERTY/QWERTY letter arrangements, modifiers and function keys. No Snap or APK support. Device validation required.


## 1.15 — log-driven fixes
Plasma uses script startup instead of systemd, PRoot shared-memory bind avoids target symlink dereferencing, and Steam checks POSIX shared memory across processes and installs missing Vulkan loader/PCI tools. A session background probe records actual Vulkan GPU enumeration and static x86-64 execution via FEX; Steam selects the Samsung ICD only if the Vulkan probe succeeds. These checks do not establish X11 Vulkan presentation or full FEX graphics support. Existing rootfs preserved.


## 1.16 — experimental DXVK GPU identity profiles
Run `ddd-gpu list`, `ddd-gpu select 1050ti` (or 1060, 1070, 1080, 1660ti, 2060, 2060super, native), then `ddd-gpu run COMMAND [ARGS]` with an existing Wine/Proton DXVK workload. Profiles change DXGI/D3D9 identity only, never VRAM or hardware features. Startup checks configuration and physical Vulkan; actual DXVK logs are captured when launched through the wrapper and exported in the diagnostic ZIP. Wine/Proton and working DXVK are prerequisites, not installed by this feature.

## 1.17
Vulkan ICD dependency search path fixed; loader diagnostics and isolated layer retry added. FEX launcher supports a separately provisioned ARM64 runtime under /opt/ddd-runtime/fex-host/usr/lib; this runtime must be supplied before the newer FEX can work. System glibc is unchanged.
