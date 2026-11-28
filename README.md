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
