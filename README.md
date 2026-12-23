# Gutur Gu

**Gutur Gu** is an open-source, offline-first local media hub, gallery, file manager, and LAN streaming app for **Android Phones**, **Android TV / Fire TV**, and **PC**.

Stream videos, photos, and files directly over your local Wi-Fi / hotspot with **zero internet usage**, **hardware-first + FFmpeg software fallback playback** (10-bit HEVC/x265, MKV, MP4, AC3/EAC3/DTS/TrueHD, AV1), **Smart Buffer**, **QuickShare**, **Private Space**, and built-in **Image & Document Tools**.

---

## Features

- **Host & Client Mode over Local Wi-Fi / Hotspot:** Turn any phone or PC into a local media server and stream to phones or Android TV / Fire TV with PIN protection (up to 10 connected devices).
- **Android TV / Fire TV UI:** Clean OTT-style interface with D-pad navigation, crisp focus rings, Overscan adjustment, Continue Watching, and `+10s / -10s` seeking.
- **Universal Video Playback (Media3 ExoPlayer + NextLib FFmpeg):**
  - Direct hardware decoding first via AndroidX Media3 ExoPlayer (`1.9.3`).
  - Automatic silent fallback to NextLib FFmpeg software decoders (`nextlib-media3ext`) when a device lacks hardware support (e.g., 10-bit HEVC Main 10 `.mkv`, AC3/EAC3/DTS/TrueHD audio).
  - HTTP Range/206 seeking, saved resume positions, and Smart Buffer for weaker 2.4 GHz networks.
- **Gallery, Files & Private Space:** Fast MediaStore gallery, custom Files workspace, and `.nomedia`-based Private Space.
- **QuickShare & Tools:** Local Wi-Fi file sharing plus built-in Image Editor, Compress/Resize/Convert, PDF/ZIP/Office tools.
- **No `MANAGE_EXTERNAL_STORAGE`:** Uses standard scoped storage / MediaStore APIs.

---

## Releases & Downloads

Pre-built APK releases are published in the [Releases](https://github.com/abhi-buddy007/guturgu-releases-/releases) section of this repository.

### Auto-Update with Obtainium
Get automatic updates directly from GitHub Releases using [Obtainium](https://obtainium.imranr.dev/):

1. Install **Obtainium** on your Android phone or TV.
2. Tap **Add App** and paste:
   ```text
   https://github.com/abhi-buddy007/guturgu-releases-
   ```
3. Or use the direct link: [Add to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/abhi-buddy007/guturgu-releases-)

---

## Building from Source

### Prerequisites
- Android Studio or JDK 21 (`JAVA_HOME` pointing to a JDK that includes `jlink`)
- Android SDK (`compileSdk = 36`, `minSdk = 23`)

### Build Commands
```bash
# Debug APK
./gradlew :app:assemblePhoneDebug

# Release APK (single ABI)
./gradlew :app:assemblePhoneRelease -Pabi=arm64-v8a
./gradlew :app:assembleTvRelease -Pabi=armeabi-v7a
```

---

## Open Source License

Gutur Gu is licensed under the **GNU General Public License v3.0 (GPL-3.0)**.
See the [LICENSE](./LICENSE) file for the full license text.

### Third-Party Open Source Libraries
- **AndroidX Media3 (ExoPlayer)** — Apache License 2.0  
  https://github.com/androidx/media
- **NextLib (`nextlib-media3ext`)** (FFmpeg decoders for Media3) — GPL-3.0  
  https://github.com/anilbeesetti/nextlib
- **OkHttp** — Apache License 2.0
- **PhotoView** — Apache License 2.0
- **ZXing / zxing-android-embedded** — Apache License 2.0
- **Kotlin Coroutines & AndroidX** — Apache License 2.0

---

## Branding & Trademarks

The source code is freely available under GPL-3.0. The **Gutur Gu** name, logo, and release signing key remain the property of the project author.
