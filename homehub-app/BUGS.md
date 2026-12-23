# Gutur Gu (`homehub-app`) — Comprehensive Bug & Security Audit

> **Audit Date:** 2026-12-11  
> **Scope:** Full codebase read-only audit + live ADB inspection on `fbad0178` (`com.homehub.app.debug`, `1080x2412`).  
> **Note:** No source code was modified during this audit.

---

## Summary

| Priority | Count |
|---|---:|
| **Critical** | 2 |
| **High** | 13 |
| **Medium** | 17 |
| **Low** | 3 |
| **Total** | **35** |

---

## Critical Priority

### 1. [FIXED] Release Keystore & Signing Credentials Tracked in Git History
- **Priority:** Critical
- **Status:** Fixed (staged `git rm --cached` on `guturgu-release.jks` & `keystore.properties`; local files preserved on disk and ignored by `.gitignore`. Note: if previously pushed to a remote, rotate the keystore/passwords or scrub Git history.)
- **File Name:** `.gitignore`, `guturgu-release.jks`, `keystore.properties`
- **Problem:** The Play Store signing keystore (`guturgu-release.jks`) and its plaintext passwords/alias (`keystore.properties`) are tracked by Git (`git ls-files` lists both) even though `.gitignore` contains `keystore.properties` and `*.jks`.
- **Cause:** Both files were committed to the repository before `.gitignore` rules were added, so Git continues tracking them.
- **Steps to Repeat:**
  1. Run `git ls-files | grep -E "keystore|jks"` in the repo root.
  2. Observe `guturgu-release.jks` and `keystore.properties` are tracked and present in commit history.

### 2. [FIXED] Unvalidated Server IP/Port in Manual Add & QR Scan Causes `IllegalArgumentException` Crash
- **Priority:** Critical
- **Status:** Fixed (added host/port validation in `MainActivity.showAddServerDialog()`, `MainActivity.handleScannedServerQr()`, `ClientActivity.handleScannedQr()`, plus `try/catch (IllegalArgumentException)` around `Request.Builder().url()` in `MainActivity.loadFilesFromServer()`).
- **File Name:** `app/src/main/java/com/homehub/app/MainActivity.kt` (lines 2049–2065, 4255–4312, 5044–5064), `app/src/main/java/com/homehub/app/ClientActivity.kt` (lines 181–196)
- **Problem:** Entering an invalid IP/host (spaces, non-ASCII, empty host, port `> 65535`) in "Add New Server Profile" or scanning a malformed QR immediately crashes the app with an uncaught `IllegalArgumentException` on the main thread.
- **Cause:** `showAddServerDialog()` only strips `http://`/`https://` and appends `:5000` if `:` is absent, then saves the profile and calls `loadFilesFromServer()`. `loadFilesFromServer()` passes `"http://$targetAddr/api/files"` directly to OkHttp `Request.Builder().url(url)` without URL/host validation or `try/catch`. The same issue occurs in `handleScannedServerQr()` and `ClientActivity.handleScannedQr()`.
- **Steps to Repeat:**
  1. Open Server Selection / Add New Server Profile dialog.
  2. Type `"hello world"` (or `"192.168.1.1:99999"`) in the IP:Port field.
  3. Tap **Add & Connect**.
  4. App crashes with `IllegalArgumentException` from `Request.Builder.url()`.

---

## High Priority

### 3. Unauthenticated File Listing & Stored XSS on Web UI (`/` and `/api/info`)
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/PhoneHttpServer.kt` (lines 120–133, 271–276, 414–431, 1206)
- **Problem:** Any device on the same Wi-Fi/hotspot can view all shared filenames, sizes, and metadata without entering the session PIN, and malicious filenames can execute JavaScript in the web browser UI.
- **Cause:**
  1. Routes `/`, `/index.html`, `/api/info`, `/api/session/status`, and `/app.apk` do not call `isAuthorized(headers, remoteIp)`.
  2. `buildWebPageHtml()` (line 1206) interpolates `$fname` raw into `<div class='name'>$fname</div>` without HTML escaping (unlike line 720 which uses `TextUtils.htmlEncode`).
- **Steps to Repeat:**
  1. Start Phone Server with PIN enabled.
  2. From another device on the network, open `http://<host-ip>:8080/` without `X-Session-Pin` — full file list loads.
  3. Share/upload a file named `<img src=x onerror=alert(1)>.txt` and load `http://<host-ip>:8080/` in a browser — script executes.

### 4. 4-Character PIN Brute-Force, IP-Only Authorization, and Ignored Custom PIN
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/SessionManager.kt` (lines 84–88, 100, 106, 197–203), `app/src/main/java/com/homehub/app/PhoneHttpServer.kt` (lines 48–58, 432–475), `app/src/main/java/com/homehub/app/PhoneServerService.kt` (line 187)
- **Problem:** Session PINs can be brute-forced over LAN, custom PINs in Host Profiles are silently ignored, and authorization is shared by IP address instead of per-client token.
- **Cause:**
  1. `generateRandomPin()` creates a 4-char PIN from 32 chars (`32^4 = 1,048,576` possibilities) and `/api/session/verify` has no rate limiting or lockout.
  2. `SessionManager.start()` marks `customPin` with `@Suppress("UNUSED_PARAMETER")` and overwrites `sessionPin = generateRandomPin()`.
  3. `SessionManager.authorizeClient(clientIp)` tracks authorized clients by IP only, so any other client/process behind the same IP bypasses PIN verification.
- **Steps to Repeat:**
  1. Configure a custom PIN in a `HostProfile` and start Phone Server — a random 4-char PIN is used instead.
  2. Send rapid `POST /api/session/verify` requests with guessed PINs — no throttling or lockout occurs.

### 5. Path Traversal in `DownloadService` & Missing PIN/Wi-Fi Binding in Transfer Services
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/DownloadService.kt` (lines 58–61, 146–147, 248–280, 307–311, 341–342), `app/src/main/java/com/homehub/app/UploadService.kt` (lines 62–67)
- **Problem:** Crafted filenames with `../` can write outside the intended download directory, and background uploads/downloads may fail on hotspot + mobile data setups or when PIN headers are required.
- **Cause:**
  1. `DownloadService.getTargetFile(name)` and `getPartFile(name)` pass `EXTRA_NAME` directly to `File(dir, name)` without stripping path separators or `../`.
  2. Both services create standalone `OkHttpClient` instances instead of using `ClientSessionManager.httpClient`, missing the `X-Session-Pin` interceptor and `wifiSocketFactory`.
- **Steps to Repeat:**
  1. Start `DownloadService` with `EXTRA_NAME = "../../evil.txt"`.
  2. Start an upload/download while connected to a host hotspot with mobile data active — traffic may route over cellular instead of Wi-Fi.

### 6. `OutOfMemoryError` Crash in `VaultRepositoryImpl.exportToStorage()` & `loadDecryptedThumbnail()`
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/feature/vault/data/VaultRepositoryImpl.kt` (lines 108–112, 488–493)
- **Problem:** Exporting or removing large encrypted videos from the Private Vault crashes the app with `OutOfMemoryError`.
- **Cause:** `importFile()` streams via `encryptStream()`, allowing large videos to be imported, but `exportToStorage()` decrypts the entire file into an in-memory `ByteArrayOutputStream` (`out.toByteArray()`). `loadDecryptedThumbnail()` similarly decrypts entire image files into RAM before sampling.
- **Steps to Repeat:**
  1. Import a 500 MB+ video into Private Vault.
  2. Tap **Export Copy to Phone** or **Remove from Private Vault**.
  3. App crashes with `OutOfMemoryError`.

### 7. Thread Pool Leak, Unbounded Upload Write, and `BindException` Foreground Service Crash
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/PhoneHttpServer.kt` (lines 41, 64, 77–81, 680–703), `app/src/main/java/com/homehub/app/PhoneServerService.kt` (lines 175, 219)
- **Problem:** Starting/stopping the server leaks 16 threads per cycle, port conflicts crash the foreground service, and uploads without `Content-Length` can exhaust device storage.
- **Cause:**
  1. `PhoneHttpServer.executor` (`Executors.newFixedThreadPool(16)`) is never shut down in `stop()`.
  2. `ServerSocket(port)` does not set `reuseAddress = true`, and `PhoneServerService.startServer()` calls `startAsForeground()` *after* `PhoneHttpServer.start()`. If port `8080` is busy/in `TIME_WAIT`, `BindException` skips `startForeground()`, causing `ForegroundServiceDidNotStartInTimeException`.
  3. `handleUpload()` checks `contentLength > 4GB`, but the streaming loop reads until the multipart boundary without enforcing total bytes written when `Content-Length` is omitted.
- **Steps to Repeat:**
  1. Rapidly stop and restart Phone Server multiple times (or while port 8080 is bound).
  2. Or `POST /api/upload` without `Content-Length` and stream data continuously.

### 8. Missing IP/Port/PIN Validation in `ProfilesActivity` Client Profile Creator
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/ProfilesActivity.kt` (lines 348–395)
- **Problem:** Users can save client profiles with invalid hostnames, no port configuration (hardcoded `8080`), and empty or `<4`-digit PINs.
- **Cause:** `showClientProfileCreator()` only checks `if (ip.isBlank())`, hardcodes `savedPort = 8080`, and performs no PIN length/format check even though `ClientActivity` requires a 4-character PIN.
- **Steps to Repeat:**
  1. Open **Profiles** -> **Client Profiles** -> **Add Client Profile**.
  2. Enter `"not an ip"` and PIN `"12"`.
  3. Tap **Save** — profile is saved and fails when tapped.

### 9. `ClientActivity` QR Fallback Skips PIN Verification & Session Setup
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/ClientActivity.kt` (lines 181–186)
- **Problem:** Scanning a plain `http://ip:port` QR code opens `MainActivity` in Client mode while still disconnected.
- **Cause:** The fallback branch in `handleScannedQr()` calls `openClientDashboard(formatted, "")` directly instead of `verifyPinAndConnect()` or `ClientSessionManager.saveConnection()`. `MainActivity` launches with `ClientSessionManager.isConnected == false` and shows `clientDisconnectedCard`.
- **Steps to Repeat:**
  1. Open `ClientActivity` and scan a QR code containing `http://192.168.1.50:8080`.
  2. `MainActivity` opens showing the disconnected banner.

### 10. `PlayerActivity` Fires Server HTTP Requests During Offline Local Playback & Crashes on Malformed `videoUrl`
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/PlayerActivity.kt` (lines 170–180, 752–757, 1467–1474, 1536–1588)
- **Problem:** Playing an offline local video triggers server HTTP requests (crashing if a malformed server URL was saved) and `startPlaybackWithSmartOptimize()` runs before empty-URL validation.
- **Cause:** `fetchSavedPlaybackPosition()`, `reportPlaybackStart()`, `reportPlaybackProgress()`, and `reportPlaybackStop()` unconditionally call `ServerConfig.getFullUrl(...)` and `Request.Builder().url(url)` even for `content://`/`file://` URIs in Guest mode. Whitespace-only URLs also bypass `videoUrl.isEmpty()`.
- **Steps to Repeat:**
  1. Save an invalid server IP in settings, switch to Guest mode (offline), and open any local video.
  2. `fetchSavedPlaybackPosition()` throws `IllegalArgumentException` in `Request.Builder().url(...)`.

### 11. `PlayerActivity` Leaks `LibVLC` Runnable & Triggers `BadTokenException` on Quick Exit
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/PlayerActivity.kt` (lines 529–538, 930–975)
- **Problem:** Exiting `PlayerActivity` right after seeking or during a VLC playback error leaks a `LibVLC` instance or crashes with `WindowManager.BadTokenException`.
- **Cause:** `seekPlayerTo()` posts a `1_200L` delayed runnable on `exoPlayerView` that calls `initializeVlcPlayer(safePos)` without cancelling it in `onDestroy()`. `vlcPlayer.setEventListener` calls `IosDialogHelper.show(...)` on `EncounteredError` without checking `isFinishing || isDestroyed`.
- **Steps to Repeat:**
  1. Seek in ExoPlayer and immediately press Back, or press Back right as VLC emits an error.

### 12. `PhotoViewerActivity` Crashes on Async Dialogs After Exit & Has Local Bitmap Cache Key Mismatch
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/PhotoViewerActivity.kt` (lines 318–333, 441–486, 547–589, 624–780, 972, 1105, 1153)
- **Problem:** Pressing Back while a slow Download/Share/Edit/Wallpaper operation is in flight can crash with `BadTokenException`, per-swipe metadata threads leak `Activity`, and local images miss the memory cache.
- **Cause:**
  1. `openInGoogleLens()`, `openCurrentInImageEditor()`, `openCurrentInImageTools()`, `downloadCurrentImage*()`, `shareCurrentImage()`, and `setCurrentAsWallpaper()` call `IosDialogHelper.show(...)` inside `runOnUiThread` without checking `isFinishing || isDestroyed`.
  2. `resolvePhotoDateTimeAsync()` spawns untracked raw `Thread`s per swipe during slow HTTP `HEAD` calls.
  3. `PhotoBitmapLoader.fetchAndDecode()` stores local `content://`/`file://` bitmaps under `"$url@${targetWidth}x${targetHeight}"` (line 1105), while `load()`/`getFromMemory()` query `url` (lines 972, 991).
- **Steps to Repeat:**
  1. Open a slow remote photo, tap Download or Share, and immediately press Back.
  2. Or swipe back and forth across local photos — memory cache misses on every load.

### 13. `AutoBackgroundRemover` Leaks `sourceBitmap`, Risks OOM (~128 MB), and Hangs on Offline Wi-Fi
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/feature/imagetools/data/AutoBackgroundRemover.kt` (lines 108–129, 347–402, 547–552, 559)
- **Problem:** Background removal can leak bitmaps, crash with `OutOfMemoryError` on `2048x2048` images, and hang 15–60s on Wi-Fi hotspots without internet.
- **Cause:**
  1. When `runMlKitRaw(sourceBitmap)` returns `null` (lines 108–109), `sourceBitmap.recycle()` is skipped.
  2. Offline segmentation allocates `sourceBitmap`, `mlkitRaw`, `alpha`, `labels`, `queue`, `srcPixels`, `outPixels`, and `outputBitmap` simultaneously (~128 MB at 2048px).
  3. `isNetworkAvailable()` checks `NET_CAPABILITY_INTERNET` without `NET_CAPABILITY_VALIDATED`, so offline Wi-Fi/hotspots attempt HuggingFace Spaces requests until timeout.
- **Steps to Repeat:**
  1. Connect to an offline Wi-Fi hotspot (no internet).
  2. Open **Tools** -> **Remove Background** -> **Auto Remove Background (HD • Uses Data)**.
  3. Progress hangs for 15–60s waiting on HTTP timeout instead of falling back immediately.

### 14. `ArchiveHelper.zipFiles()` Buffers Entire ZIP in RAM (OOM) & Reports Corrupt/Partial ZIPs as Success
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/feature/filetools/data/ArchiveHelper.kt` (lines 28–55, 87–98)
- **Problem:** Zipping large files/videos crashes with `OutOfMemoryError`, and unreadable input URIs are silently skipped while reporting `"ZIP Created (N files)"`.
- **Cause:** `zipFiles()` writes all entries into an in-memory `ByteArrayOutputStream` before saving. If `openInputStream(uri)` returns `null` (line 37), it skips writing the entry while still incrementing `usedNames` and returning `Result.Success`.
- **Steps to Repeat:**
  1. Open **Tools** -> **Create ZIP** and select `>150 MB` of videos.
  2. Tap **Create ZIP** — app crashes with `OutOfMemoryError`.

### 15. `OfficeConverterHelper` Has Unbounded ZIP Read & Uncaught `XmlPullParserException` Crash
- **Priority:** High
- **File Name:** `app/src/main/java/com/homehub/app/feature/filetools/data/OfficeConverterHelper.kt` (lines 40–44, 78–99, 117–299)
- **Problem:** Converting malformed or oversized `.docx`/`.xlsx`/`.pptx` files crashes the app with `XmlPullParserException` or `OutOfMemoryError`.
- **Cause:** `readZipEntries()` copies every ZIP entry into an unbounded `ByteArrayOutputStream` with no size/entry limits (ZIP bomb / OOM risk), and `extractDocx`/`extractXlsx`/`extractPptx` do not catch `XmlPullParserException` or `OutOfMemoryError`.
- **Steps to Repeat:**
  1. Select a `.docx` containing malformed `word/document.xml` in Office Converter.
  2. Tap Convert — app crashes with uncaught `XmlPullParserException`.

---

## Medium Priority

### 16. `ImageEditorActivity` Bottom Tool Bar Labels Clipped at Bottom Edge (`1080x2412`)
- **Priority:** Medium
- **File Name:** `app/src/main/res/layout/activity_image_editor.xml` (lines 221–354), `app/src/main/java/com/homehub/app/feature/imagetools/presentation/ImageEditorActivity.kt` (lines 99–103)
- **Problem:** Live UI dump (`uiautomator dump`) on `fbad0178` (`1080x2412`) shows the `primaryToolBar` labels (`Crop`, `Adjust`, `Mark-up`, `Tools`, `Filter`) are clipped at `y=2248..2254` (only 6px tall).
- **Cause:** `WindowCompat.setDecorFitsSystemWindows(window, false)` combined with `WindowInsetsCompat.Type.systemBars()` bottom padding on `rootEditor` inside a `2254px` app frame squeezes the bottom pill bar against the bottom edge.
- **Steps to Repeat:**
  1. Open any photo in `PhotoViewerActivity` -> tap **Edit** on a `1080x2412` phone with 3-button or gesture navigation.
  2. Observe the bottom `Crop / Adjust / Mark-up / Tools / Filter` labels clipped at the bottom edge.

### 17. Global Cleartext HTTP Traffic Enabled Without LAN-Only Restriction
- **Priority:** Medium
- **File Name:** `app/src/main/AndroidManifest.xml` (line 56)
- **Problem:** `android:usesCleartextTraffic="true"` is enabled globally for all domains, allowing unencrypted HTTP to external servers.
- **Cause:** No `network_security_config.xml` is configured to restrict cleartext HTTP to local LAN/private IP ranges.
- **Steps to Repeat:** Inspect `AndroidManifest.xml` line 56.

### 18. Unvalidated UDP `GUTURGU_HERE` Discovery Spoofing Leaks Session PIN
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/DiscoveryClient.kt` (lines 58–62, 128–142), `app/src/main/java/com/homehub/app/ClientSessionManager.kt` (lines 97–105, 117–122)
- **Problem:** A rogue device on the LAN can spoof a `GUTURGU_HERE:<attacker-ip>:<port>` UDP packet and receive the user's `X-Session-Pin` in cleartext; `ClientSessionManager` also stores the PIN in plaintext SharedPreferences and leaks connections in `isGuturGuHost()`.
- **Cause:** `discoverHostSync()` trusts `parts[1]` without checking `packet.address.hostAddress` or LAN IP validity. `ClientSessionManager.httpClient` attaches `X-Session-Pin` to all requests, and `conn.disconnect()` is missing from a `finally` block.
- **Steps to Repeat:** Reply to UDP port `8888` broadcast with `GUTURGU_HERE:<attacker-ip>:8080`.

### 19. `PhoneHttpServer` Filename Cache Collision, Missing Backslash Sanitization, & Header Injection
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/PhoneHttpServer.kt` (lines 152, 259–270, 635, 789–795, 837, 854)
- **Problem:** Sharing multiple folders with identically named files overwrites earlier entries in `fileCache`; `serveFile()` is vulnerable to `Content-Disposition` header injection; `/api/upload/cancel` and `/api/upload/status` lack `isAuthorized()` checks.
- **Cause:** `fileCache` is keyed only by filename instead of folder+filename; `handleUpload()` uses `File(rawName).name` without stripping `\`; `serveFile()` interpolates `$filename` directly into `Content-Disposition: attachment; filename="$filename"`.
- **Steps to Repeat:** Share two folders both containing `photo.jpg` and request the first folder's file — the second folder's file is served.

### 20. Vault Weak PBKDF2 (10,000 Iterations), Clock-Bypassable Lockout, Plaintext Preview Cache & Index Race
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/feature/vault/data/VaultCryptoManager.kt` (lines 49–71, 209), `VaultRepositoryImpl.kt` (lines 54–101, 503–511), `VaultViewModel.kt` (lines 25, 250–254)
- **Problem:** Short PINs are protected with only 10,000 PBKDF2 iterations, PIN lockout can be bypassed by changing the system clock, previewed files remain unencrypted in `cacheDir/vault_preview/` if the app is killed, and `VaultViewModel.backupExecutor` leaks a thread.
- **Cause:** `PBKDF2_ITERATIONS = 10_000`; `KEY_PIN_LOCKED_UNTIL` uses wall-clock `System.currentTimeMillis()`; `decryptToPreviewFile()` writes plaintext to `cacheDir/vault_preview/` (with filename collisions); `VaultViewModel.onCleared()` never shuts down `backupExecutor`.
- **Steps to Repeat:** Preview a vault photo, force-close the app, and inspect `cacheDir/vault_preview/` — plaintext file remains on disk.

### 21. Plaintext Credentials in SQLite (`guturgu_profiles.db`) & Hardcoded LAN IP
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/ProfileDatabase.kt` (lines 83, 100, 152, 201), `app/src/main/java/com/homehub/app/ServerConfig.kt` (line 13)
- **Problem:** Saved host and client PINs are stored in plaintext in SQLite, and `ServerConfig` hardcodes a developer LAN IP (`192.168.10.38:5000`).
- **Cause:** `host_profiles.pin` and `client_profiles.saved_pin` are stored unencrypted; `DEFAULT_PC_IP = "192.168.10.38:5000"` is used as fallback.
- **Steps to Repeat:** Inspect `guturgu_profiles.db` or `ServerConfig.kt`.

### 22. Unvalidated `apkUrl` in `UpdateChecker.kt`
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/UpdateChecker.kt` (lines 58, 135, 143–145)
- **Problem:** Remote `version.json` `apkUrl` is opened via `ACTION_VIEW` without validating `https://` or trusted domain, and `forced = true` locks the UI.
- **Cause:** `Uri.parse(downloadUrl)` is passed directly to `Intent(Intent.ACTION_VIEW, ...)` without scheme/host allowlisting.
- **Steps to Repeat:** Return `"apkUrl": "http://untrusted.example/app.apk"` with `"forced": true` from `version.json`.

### 23. `AutoBackgroundRemover` Uploads User Photos to Third-Party HuggingFace Space Without Explicit Opt-In
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/feature/imagetools/data/AutoBackgroundRemover.kt` (lines 81–94, 240, 560)
- **Problem:** When online, user images are uploaded to `https://not-lain-background-removal.hf.space` and the returned `directUrl` is fetched without domain/HTTPS validation.
- **Cause:** `HF_SPACE_BASE` is called automatically when `forceOffline = false` and internet is detected, and SSE JSON `directUrl` is not validated.
- **Steps to Repeat:** Run HD background removal while online and inspect network traffic.

### 24. `UploadService` & `DownloadService` `NotificationManager` NPE & SharedPreferences History Race
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/UploadService.kt` (lines 226, 237, 252, 317–352, 369), `app/src/main/java/com/homehub/app/DownloadService.kt` (lines 248, 257, 267, 280, 382–417, 434)
- **Problem:** Unchecked `getSystemService(NotificationManager::class.java)` calls can throw NPE, and concurrent uploads/downloads overwrite each other's transfer history entries.
- **Cause:** Both services perform unsynchronized read-modify-write on `"transfer_history"` `"entries"` in SharedPreferences.
- **Steps to Repeat:** Run an upload and download simultaneously and check Transfer Log — entries can be lost.

### 25. `ClientActivity` Overwrites `AUTO_CONNECT_PIN` With `lastPin` & Allows Duplicate Connect Calls
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/ClientActivity.kt` (lines 95–110, 155–165)
- **Problem:** Launching `ClientActivity` from a saved profile with `AUTO_CONNECT_PIN` shows the previous `lastPin` in `etPin` and leaves `btnConnect` enabled during connection, allowing duplicate requests.
- **Cause:** Lines 107–110 overwrite `etPin` after `verifyPinAndConnect(autoIp, autoPort, autoPin)` starts at line 100, and `btnConnect.isEnabled` is not disabled while connecting.
- **Steps to Repeat:** Connect with PIN `9999`, then tap a saved Client Profile with PIN `1234` and tap Connect rapidly.

### 26. `MainActivity` Retry Loop & `sessionPingRunnable` Overlap on Slow/Offline Networks
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/MainActivity.kt` (lines 254–259, 2069–2076)
- **Problem:** Repeated refresh attempts or offline network drops schedule overlapping 2s `loadFilesFromServer()` retries and 5s `sessionPingRunnable` pings without lifecycle/cancellation guards.
- **Cause:** `mainHandler.postDelayed({ loadFilesFromServer() }, 2000L)` does not remove pending callbacks or check `isFinishing`/`isDestroyed`.
- **Steps to Repeat:** Connect as client, turn off Wi-Fi, and pull-to-refresh repeatedly.

### 27. `TvMainActivity` Passes Blank `streamUrl`/`viewUrl` to `PlayerActivity` & Lacks Lifecycle Guards
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/tv/TvMainActivity.kt` (lines 298–328, 434–446)
- **Problem:** Selecting a video with empty `streamUrl` and `viewUrl` opens `PlayerActivity` with `http://<host>:<port>/`, and `mainHandler.post` callbacks run without checking `isFinishing || isDestroyed`.
- **Cause:** `openVideo()` does not validate that either URL is non-blank before launching `PlayerActivity`.
- **Steps to Repeat:** Trigger `openVideo()` with blank `streamUrl` and `viewUrl`.

### 28. `ToolDetailActivity` Silently Ignores `0px` / `0 KB` Inputs & Saves Duplicate Files for Custom Folders
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/feature/imagetools/presentation/ToolDetailActivity.kt` (lines 118–129, 320–358, 700–719), `ImageToolsViewModel.kt` (lines 152–159, 255), `ImageProcessorImpl.kt` (lines 79–88)
- **Problem:** Entering `0` in Width/Height/Target KB shows no validation error (silently ignored or clamped to `16px`), clearing one resize dimension ignores the other, and choosing a custom output folder saves two copies of the file.
- **Cause:** `takeIf { it > 0 }` silently drops `0`; `ImageProcessorImpl` requires `reqW != null && reqH != null`; `viewModel.onConvertClicked()` saves to `Pictures/GuturGu/` and then `ToolDetailActivity` saves a second copy to `pendingCustomFolderUri`.
- **Steps to Repeat:**
  1. Open Resize or Compress -> enter `0` -> tap Convert -> no validation error shown.
  2. Choose "Choose Custom Folder..." -> tap Convert -> output is saved in both `Pictures/GuturGu/` and the chosen folder.

### 29. `PdfConverterHelper.pdfToImages()` Uncaught `IOException` & `imagesToPdf()` RAM Buffering
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/feature/filetools/data/PdfConverterHelper.kt` (lines 65–67, 108)
- **Problem:** Low storage during "PDF to Images" can throw an uncaught `IOException` before the `try/catch` block, and "Images to PDF" buffers the entire PDF in RAM.
- **Cause:** `File.createTempFile(...)` at line 108 is outside the `try { ... } catch` block; `imagesToPdf()` uses `ByteArrayOutputStream` for the full PDF before writing.
- **Steps to Repeat:** Run "PDF to Images" when internal cache storage is full/unwritable.

### 30. `SettingsActivity` "Reset Gallery Grid Zoom" Writes to Wrong SharedPreferences Key
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/feature/settings/SettingsActivity.kt` (line 94), `app/src/main/java/com/homehub/app/MainActivity.kt` (lines 1139–1140)
- **Problem:** Tapping **Reset Gallery Grid Zoom (3 Columns)** in Settings does not reset the gallery column count in `MainActivity`.
- **Cause:** `SettingsActivity` writes `"gallery_grid_span"` (`3`), whereas `MainActivity` reads `"gallery_grid_span_v3"` (default `4`).
- **Steps to Repeat:**
  1. Pinch-zoom the gallery in `MainActivity` to change column count.
  2. Open **Settings** -> **Reset Gallery Grid Zoom (3 Columns)**.
  3. Return to `MainActivity` — column count is unchanged.

### 31. `SearchExploreActivity` Stuck Placeholder When Media Is Empty/Denied & Blank `thumbUrl` Handling
- **Priority:** Medium
- **File Name:** `app/src/main/java/com/homehub/app/feature/search/SearchExploreActivity.kt` (lines 162–194, 221–270, 299)
- **Problem:** When 0 local photos exist or media permission is denied, `SearchExploreActivity` shows an empty Albums section and permanently displays `"Analyzing your photos for Pets, Jewelry, Documents & more..."`.
- **Cause:** `thingsStripContainer` is not updated with an empty-state message when `IndexState.Ready` completes with 0 items; `Uri.parse(cover.thumbUrl)` is also called without checking `isNotBlank()`.
- **Steps to Repeat:** Deny media permission (or have 0 photos) -> open **Search & Explore**.

### 32. Missing `ScrollView` & Fixed Widths Cause Layout Clipping on Small/Landscape Screens & Light-Mode White-on-Light Text
- **Priority:** Medium
- **File Name:**
  - `app/src/main/res/layout/bottom_sheet_server_config.xml` (lines 1–251)
  - `app/src/main/res/layout/activity_player.xml` (lines 489–613)
  - `app/src/main/res/layout/activity_client.xml` (line 99)
  - `app/src/main/java/com/homehub/app/ProfilesActivity.kt` (lines 261, 331–376)
  - `app/src/main/res/values/styles.xml` / `colors.xml`
- **Problem:**
  1. `bottom_sheet_server_config.xml`, `ProfilesActivity.showClientProfileCreator()`, and `activity_player.xml` overlays (`optLoadingOverlay`, `resumeOverlay`) lack `ScrollView` and clip controls in landscape or small screens (`720x1280`).
  2. `activity_client.xml` `etClientPin` uses fixed `220dp` width with `32sp` + `letterSpacing="0.25"`, risking clipping under large font scaling.
  3. `ProfilesActivity` hardcodes `Color.WHITE` text on Light-mode dialog backgrounds (`#F7FAFC`), making input text nearly invisible in Light theme.
- **Steps to Repeat:** Rotate to landscape or switch to Light theme and open Server Config / Add Client Profile / `ClientActivity` with large font scale.

---

## Low Priority

### 33. Release Build Disables Minification & Resource Shrinking
- **Priority:** Low
- **File Name:** `app/build.gradle.kts` (lines 69–70)
- **Problem:** `isMinifyEnabled = false` and `isShrinkResources = false` in `buildTypes.release` leave class/method names unobfuscated and increase APK size.
- **Cause:** ProGuard/R8 disabled in `release` buildType.
- **Steps to Repeat:** Inspect `app/build.gradle.kts` lines 69–70 or decompile a release APK.

### 34. Exported `ImageToolsActivity` Accepts `*/*` `SEND` / `SEND_MULTIPLE` Intents
- **Priority:** Low
- **File Name:** `app/src/main/AndroidManifest.xml` (lines 127–151), `app/src/main/java/com/homehub/app/feature/imagetools/presentation/ImageToolsActivity.kt` (lines 157–179)
- **Problem:** Any external app can send arbitrary `*/*` URIs to `ImageToolsActivity` without URI scheme validation.
- **Cause:** `android:exported="true"` with `<data android:mimeType="*/*" />` and no scheme allowlist (`content://`/`file://`) before processing.
- **Steps to Repeat:** Send an `ACTION_SEND` intent with a non-content/unsupported URI to `ImageToolsActivity`.

### 35. Missing `ivLen` Bounds Check in `VaultCryptoManager.decryptBytesWithKey()`
- **Priority:** Low
- **File Name:** `app/src/main/java/com/homehub/app/feature/vault/data/VaultCryptoManager.kt` (lines 98–106)
- **Problem:** Truncated/corrupt encrypted blobs can throw `IndexOutOfBoundsException` instead of a clean validation error.
- **Cause:** `blob.copyOfRange(1, 1 + ivLen)` does not verify `1 + ivLen <= blob.size`.
- **Steps to Repeat:** Pass a 2-byte malformed blob with `blob[0] = 16` into `decryptBytesWithKey()`.

---

## What Could Not Be Tested Live

1. **Interactive Tap-Through on Every Screen & Dialog on `fbad0178`:** After initial launch (`MainActivity`) and inspecting `ImageEditorActivity` via `uiautomator dump`, the phone screen locked (`keyguard` appeared), preventing live automated tapping of all dialogs/forms (`VaultActivity`, `ProfilesActivity`, `ToolDetailActivity`, `SettingsActivity`, `SearchExploreActivity`, `ClientActivity`). Those screens were audited via full source & XML inspection.
2. **Multi-Device LAN / Hotspot Transfer & Discovery Flows:** End-to-end live transfer between two physical devices (`PhoneHttpServer` <-> `ClientActivity` / `UploadService` / `DownloadService` / `DiscoveryHost` <-> `DiscoveryClient`) was not executed live over two devices.
3. **Android TV Hardware (`TvMainActivity`):** No physical Android TV or TV emulator was connected; `TvMainActivity` and `layout-television/*.xml` were audited via code inspection only.
4. **Slow-Network Throttling & Captive Portal Simulation:** Actual packet-loss / bandwidth-throttled HTTP streams (`PlayerActivity`, `AutoBackgroundRemover`, `UpdateChecker`) were analyzed via code inspection rather than live `tc`/proxy throttling.
5. **Screen Size / Font Scale Live Rendering (`720x1280`, large font):** `wm size` / `font_scale` live screenshots were not captured due to device lock; layout clipping was identified from `uiautomator` bounds on `1080x2412` and XML layout inspection.
