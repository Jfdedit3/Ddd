# Ddd 2.1

Restores the original Ddd Android interface, console, keyboard, foreground service, APK updater and diagnostic ZIP. Only the Ubuntu image is replaced. The build downloads the official DroidDeck Ubuntu 26.04 ARM64 runtime (ubuntu-r1-rc6) and matching Plasma desktop delta, verifies the published SHA-256 checksums, applies the desktop overlay and adds the X11 compatibility packages required by Ddd's existing SDL frontend. The previous Ubuntu directory is backed up during installation. No DroidDeck Android launcher is included. The upstream image is a release candidate; this is not the upstream Wayland engine. Hardware Vulkan/FEX remain device-dependent and are not validated by the rootfs build. See https://github.com/Droid-Deck/DroidDeck and https://github.com/Droid-Deck/DroidDeck-Components.

Version 2.2: The verified rootfs is published in ordered 1 GiB parts, each with its own SHA-256. The app downloads and resumes each part, then extracts the concatenated gzip stream without building a second giant archive.

2.4 restores Breeze Dark with a neutral Ddd wallpaper (one-time migration with backup), synchronizes Android network state and DNS, runs a guest-private NetworkManager compatibility service, exports TCP/DNS/HTTPS and desktop migration diagnostics, and attempts to provision missing pinned Vulkan/FEX components. Actual device execution is not established by build tests.

2.5 fixes the Qt appearance tool's premature launch, restores a local Steam launcher and application menu, starts guest PipeWire services with diagnostics, and adds a separate Vulkan logical-device/graphics queue smoke test. Android audio output and full Direct3D rendering are not claimed verified.

2.6 adds authenticated loopback-only PCM playback from a private PipeWire/Pulse sink to Android AudioTrack (no microphone access), corrects guest-private PipeWire access and adds a minimal dynamically linked x86-64 libc FEX smoke test. Remaining systemd/udev/UPower/BlueZ limitations are inherent to non-root PRoot; no fake success is reported. Actual sound and dynamic FEX execution require device testing.

2.7 repairs the existing Plasma 6 bottom panel once, preserving widget configurations and pinned apps, using the documented widget index and fill-length API. It backs up the original panel configuration and exports panel.log. No rootfs change.

2.8 fixes startup when the optional dynamic FEX probe asset is missing. The probe is packaged as a .bin and its exact bytes, panel and audio scripts are checked inside both APK variants. Steam's missing data symlink is restored without deleting user directories. The console reports the installed APK version.

2.9 creates the Android playback sink directly inside PipeWire using a server-side adapter, waits for the actual sink and monitor, and uses the real XRandR system library for Steam after a successful output probe. Steam GPU topology was already confirmed on 2.8. Actual sound, Steam UI and Direct3D workloads require device validation.

2.10: Audio no longer aborts on early default-sink metadata failure; playback is explicitly routed to the private Android sink, the monitor is checked first, and failed services retry up to three times. Steam uses desktop mode and can retry once with a real Mesa lavapipe ICD and stock CEF options after exit 139, if available. This isolates the UI crash without disabling hardware Vulkan globally. Actual playback and Steam UI still need device validation.
