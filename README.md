# GuturGu Releases

![Latest Release](https://img.shields.io/badge/version-v1.0.67-7C3AED?style=for-the-badge)
![Platform](https://img.shields.io/badge/Platform-Android%20%7C%20Android%20TV%20%7C%20Linux%20%7C%20Windows-10B981?style=for-the-badge)
![Wi-Fi / Hotspot](https://img.shields.io/badge/Network-Wi--Fi%20%2F%20Hotspot%20(No%20Internet%20Data)-3B82F6?style=for-the-badge)

**GuturGu** lets you turn one device into a **local server** over **Wi-Fi or Hotspot**, so you can easily watch its videos, view photos, and share files on any other phone, Android TV, or PC — **without using any internet data**. (Wi-Fi or Hotspot is only used to connect devices together.)

> **Official Website:** https://guturguapp.blogspot.com/p/app.html  
> **Latest Release:** [Download GuturGu v1.0.67 APK](https://github.com/abhi-buddy007/guturgu-releases-/releases/download/latest/guturgu-v1.0.67.apk)

---

## Downloads

| Platform | Package | Link |
|---|---|---|
| **Android Phone & TV (v1.0.67)** | Signed APK (`~52 MB`) | [Download guturgu-v1.0.67.apk](https://github.com/abhi-buddy007/guturgu-releases-/releases/download/latest/guturgu-v1.0.67.apk) |
| **Linux Desktop Server** | `GuturGu-Linux-Server.zip` | [Download Linux Server](https://github.com/abhi-buddy007/guturgu-releases-/releases/download/latest/GuturGu-Linux-Server.zip) |
| **Windows Desktop Server** | `GuturGu-Windows-Setup.zip` | [Download Windows Server](https://github.com/abhi-buddy007/guturgu-releases-/releases/download/latest/GuturGu-Windows-Setup.zip) |

---

## How It Works

1. **Start Server (Host Device):** Open GuturGu on the device that has your movies, photos, or files and start the server.
2. **Connect via Wi-Fi or Hotspot:** Connect your other phone or Android TV to the same Wi-Fi or Hotspot (zero internet data is consumed while streaming or transferring).
3. **Stream & Share Easily:** Scan the QR code or auto-discover on the local network to browse, stream HD videos, view photos, and download files directly from the server device.

---

## Key Features

- **Local Wi-Fi / Hotspot Server Streaming & Sharing**
  - Host a local media & file server directly from your Android phone or PC (`Host Mode`) and stream HD videos, music, photos, and documents to any nearby phone or Android TV (`Client Mode`).
  - Instant **QR Code** & **UDP auto-discovery** with PIN-protected session access.
- **Google Photos-Style Gallery & Built-in Players**
  - Smooth mosaic gallery with fast date scrubber, pinch-to-zoom `PhotoView`, swipe-to-dismiss, and multi-select batch actions (Share, Delete, Move to Private).
  - Powered by **LibVLC** for smooth MKV/MP4/HEVC video playback with resume progress.
- **Smart File Manager & Custom App Workspace (`My Folders`)**
  - Date-grouped file browser (`Today`, `Yesterday`) with instant filters (`PDF`, `DOC`, `ZIP`, `APK`, `Audio`).
  - Dedicated **My Folders** workspace to create custom folders and import files via Android SAF File Picker.
- **Built-in Image & PDF Tools**
  - **Image Editor:** Native Crop & Straighten, Brightness/Contrast/Saturation adjustments, ColorMatrix filters, Markup (Pen, Highlighter, Text), and Vignette/Frames.
  - **Utility Hub:** Compress Image, Resize Image, Convert Format (WebP/JPG/PNG), Background Removal, Photos to PDF, PDF to Images, and Create ZIP.
- **Private Space**
  - PIN-protected hidden folder (`.nomedia`) inside app storage so private photos, videos, and files stay out of public gallery apps.

---

## How to Install on Android

1. Download **`guturgu-v1.0.67.apk`** from the link above (or from the [Releases](https://github.com/abhi-buddy007/guturgu-releases-/releases/tag/latest) page).
2. Open the APK file and tap **Install** (allow *Install unknown apps* if prompted).
3. **Play Protect Tip:** Since this APK is distributed outside the Google Play Store, Google Play Protect may show a scan prompt during installation or updates. To avoid this popup, you can turn off *"Scan apps with Play Protect"* in **Play Store → Profile → Play Protect → Settings**.

---

## Auto-Update Endpoint

The Android app checks for updates from this public repository without requiring any authentication tokens:

- **Version Manifest:** `https://abhi-buddy007.github.io/guturgu-releases-/version.json`
- **APK Asset:** `https://github.com/abhi-buddy007/guturgu-releases-/releases/download/latest/guturgu-v1.0.67.apk`
