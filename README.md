<div align="center">

<img src="fastlane/metadata/android/en-US/images/icon.png" alt="Gutur Gu Logo" width="110" />

# Gutur Gu

**Offline-first local media hub, gallery, file manager & LAN streaming app for Android Phones, Android TV / Fire TV, and PC.**

[![License: GPL v3](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](./LICENSE)
[![Latest Release](https://img.shields.io/github/v/release/abhi-buddy007/guturgu-releases-?label=Stable&color=10b981)](https://github.com/abhi-buddy007/guturgu-releases-/releases/tag/latest)
[![Beta Release](https://img.shields.io/badge/Beta-v1.0.80--beta-f59e0b)](https://github.com/abhi-buddy007/guturgu-releases-/releases/tag/beta)
[![Platform](https://img.shields.io/badge/Platform-Android%206.0%2B%20%7C%20Android%20TV-6366f1)](#features)
[![Obtainium](https://img.shields.io/badge/Get%20it%20on-Obtainium-7c3aed)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/abhi-buddy007/guturgu-releases-)

<br />

<img src="fastlane/metadata/android/en-US/images/featureGraphic.png" alt="Gutur Gu Banner" width="760" />

</div>

---

## Downloads

| Channel | Version | Architecture | Link |
| :--- | :--- | :--- | :--- |
| **Stable** | `v1.0.69` | `arm64-v8a` (~14.7 MB) / `armeabi-v7a` (~14.3 MB) | [GitHub Release (`latest`)](https://github.com/abhi-buddy007/guturgu-releases-/releases/tag/latest) |
| **Beta** | `v1.0.80-beta` | `arm64-v8a` (~14.7 MB) / `armeabi-v7a` (~14.3 MB) | [GitHub Release (`beta`)](https://github.com/abhi-buddy007/guturgu-releases-/releases/tag/beta) |
| **Website** | Latest | Direct Downloads & Guides | [guturguapp.blogspot.com](https://guturguapp.blogspot.com/p/gutur-gu.html) |
| **Obtainium** | Auto-Update | GitHub Releases | [Add to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/abhi-buddy007/guturgu-releases-) |

> **Which APK should I install?**  
> Use **`arm64-v8a`** for most modern Android phones. Use **`armeabi-v7a`** for older phones, Android TV boxes, and Fire TV Sticks.

---

## Features

- **Host & Client Mode over Local Wi-Fi / Hotspot** — Turn any phone or PC into a local media server and stream across devices with **zero internet usage**, PIN protection, and support for up to 10 connected clients.
- **Android TV / Fire TV Interface** — Clean OTT-style UI with D-pad navigation, crisp focus rings, Overscan calibration, Continue Watching, and `+10s / -10s` seeking.
- **Universal Video Playback (Media3 + NextLib FFmpeg)** —
  - Hardware-first decoding via **AndroidX Media3 ExoPlayer (`1.9.3`)**.
  - Automatic silent fallback to **NextLib FFmpeg (`nextlib-media3ext`)** for 10-bit HEVC/x265, AV1, AC3, EAC3, DTS, and TrueHD.
  - Chained `SeekHead` MKV seeking fix for instant scrubbing on large `mkvmerge v66+` files.
  - HTTP Range/206 seeking, resume positions, and Smart Buffer for weaker 2.4 GHz Wi-Fi networks.
  - Optional 4K → 1080p optimization for videos under 500 MB with live progress overlay.
- **Gallery, Files & Private Space** — Fast MediaStore gallery, custom Files workspace, and `.nomedia`-based Private Space.
- **QuickShare & Built-in Tools** — Local Wi-Fi file sharing plus Image Editor, Compress/Resize/Convert, PDF, ZIP, and Office tools.
- **Privacy First** — No cloud tracking, no internet required for LAN streaming, and **no `MANAGE_EXTERNAL_STORAGE` permission**.

---

## Project Structure

```text
.
├── homehub-app/    # Android Phone & Android TV / Fire TV app (Kotlin + Media3)
├── desktop/        # PC server & GUI helper scripts (Python)
├── fastlane/       # Store metadata, app icon & feature graphic
├── LICENSE         # GNU General Public License v3.0
└── README.md
```

---

## Building from Source

### Prerequisites
- **JDK 21** (including `jlink`)
- **Android SDK** (`compileSdk = 36`, `minSdk = 23`)

### Build Commands
```bash
cd homehub-app

# Debug APK
./gradlew :app:assemblePhoneDebug

# Release APKs (single ABI)
./gradlew :app:assemblePhoneRelease -Pabi=arm64-v8a
./gradlew :app:assemblePhoneRelease -Pabi=armeabi-v7a
./gradlew :app:assembleTvRelease -Pabi=armeabi-v7a
```

---

## Open Source License

Gutur Gu is licensed under the **GNU General Public License v3.0 (GPL-3.0)**.  
See [LICENSE](./LICENSE) for the full license text.

### Credits & Third-Party Libraries
- **[AndroidX Media3 (ExoPlayer)](https://github.com/androidx/media)** — Apache License 2.0
- **[NextLib (`nextlib-media3ext`)](https://github.com/anilbeesetti/nextlib)** — GPL-3.0
- **[OkHttp](https://square.github.io/okhttp/)** — Apache License 2.0
- **[PhotoView](https://github.com/Baseflow/PhotoView)** — Apache License 2.0
- **[ZXing](https://github.com/zxing/zxing)** — Apache License 2.0

---

## Contributing

Bug reports, feature ideas, and pull requests are welcome! Please see [CONTRIBUTING.md](./CONTRIBUTING.md) before opening a PR.

## Branding & Trademarks

The source code is freely available under GPL-3.0. The **Gutur Gu** name, logo, and official release signing keys remain the property of the project author.
