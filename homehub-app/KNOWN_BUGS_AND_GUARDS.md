# Gutur Gu — Known Bugs & Mandatory Pre-Change Guards

> **Rule:** Before modifying networking, streaming, uploads, playback, photo loading, Files workspace, Private Space, or build scripts, check this checklist and verify none of these regressions are reintroduced.

---

## 1. Upload Resume Corruption (`offset > 0` Missing Header)
- **Symptom:** Uploaded `.mkv`/`.mp4` arrives on PC with garbage bytes at offset 0 (e.g., missing `1a 45 df a3` MKV/EBML header) and fails in ExoPlayer/VLC with `EBML header parsing failed` / `UnrecognizedInputFormatException`.
- **Root Cause:** `UploadService.kt` sent only the tail bytes (`stream.skip(offset)`) on resume, while servers wrote them starting at byte 0 of a new file without verifying server `.part` size.
- **Guard / Fix:**
  - `UploadService.kt` sends `X-Upload-Id`, `X-Upload-Offset`, and `X-Upload-Total-Bytes` headers.
  - Before resuming (`offset > 0`), `queryServerPartOffset()` calls `GET /api/upload/status?id=<id>`. If missing or mismatched, reset to `offset = 0L`.
  - `guturgu_server.py` enforces exact `.part` file size match (else returns `409 resume_mismatch`) and validates `expected_total` before `tmp_file.replace(dest_file)`.
  - `PhoneHttpServer.kt` rejects `x-upload-offset > 0` with `409 resume_mismatch` since it doesn't persist `.part` resume state.

## 2. Partial Upload Visible / Cancel Not Forceful
- **Symptom:** Cancelling an upload mid-way (or from notification while paused) left partial files on the server or kept the notification alive.
- **Root Cause:** Direct writes to `dest_file` without boundary check; `ACTION_CANCEL` didn't abort `ContentUriRequestBody` reads or immediately clear foreground notification.
- **Guard / Fix:**
  - `ContentUriRequestBody.kt` checks `isAborted()` before every 256 KB read/write.
  - `UploadService.kt` & `DownloadService.kt` immediately call `activeCall?.cancel()`, `notifyServerCancel(name, id)`, `stopForeground(STOP_FOREGROUND_REMOVE)`, cancel notification ID, release WakeLock, and `stopSelf()` on `ACTION_CANCEL`.
  - `guturgu_server.py` implements `POST /api/upload/cancel` (deletes `.guturgu_upload_<id>.part`) and hides dotfiles from `/api/files`.

## 3. `guturgu_server.py` `wbufsize` Buffering & `BrokenPipeError`
- **Symptom:** Videos fail to start playing and PC terminal prints `BrokenPipeError: [Errno 32]` inside `socketserver.finish()` -> `self.wfile.close()`.
- **Root Cause:** Setting `wbufsize = 256 * 1024` buffered small HTTP headers/JSON responses and failed on early client socket close during seek probes.
- **Guard / Fix:** Keep `wbufsize = 0` (unbuffered responses), `rbufsize = 512 * 1024`, `chunk_size = 128 * 1024` for fast Range seeks, and override `finish()` to ignore `(BrokenPipeError, ConnectionResetError, OSError)`.

## 4. Transcoded Stream Seeking Broken (`knownDurationMs == 0`)
- **Symptom:** SeekBar cannot seek forward/backward on videos opened via live transcoding (`?quality=...`).
- **Root Cause:** Starting directly on a `pipe:1` fragmented MP4 meant `ExoPlayer` never saw the file's real duration (`knownDurationMs` stayed `0`), and `isCurrentMediaItemSeekable == false` triggered an unwanted VLC fallback.
- **Guard / Fix:**
  - Always open streams on Direct `Original` first so `knownDurationMs` is captured and full `Range`/`206` seeking works immediately with 0% PC CPU.
  - Only allow silent auto-downgrade (`4.5s` continuous buffering -> `720p` -> `480p` -> `360p`, **no Toast/popup**) after `knownDurationMs > 0L`.
  - On transcoded streams, `seekPlayerTo(posMs)` restarts `?quality=<q>&t=<sec>` and tracks `streamOffsetMs` so `getPlayerPositionMs()` and SeekBar stay accurate.
  - Guard ExoPlayer's VLC fallback with `&& !isTranscodedStream`.
  - Keep `btnQuality` (`Auto`) `android:visibility="visible"` in `activity_player.xml`.

## 5. Photo Viewer Blocked by Video Thumbnail Probes
- **Symptom:** Clicking a photo in Client mode opens `PhotoViewerActivity` with a blank screen / photo doesn't load.
- **Root Cause:** `PhotoBitmapLoader` used only `Executors.newFixedThreadPool(2)` shared by both photos and slow HTTP `MediaMetadataRetriever` (`fetchVideoFrame`) calls on 1.4+ GB videos, starving photo loading.
- **Guard / Fix:** Keep `executor = Executors.newFixedThreadPool(4)` strictly for photos/thumbnails and `videoFrameExecutor = Executors.newSingleThreadExecutor()` isolated for `fetchVideoFrame()`.

## 6. PC Server Connection Failures (Firewall / Docker IP / 2.4 GHz)
- **Root Causes:**
  - Ubuntu `ufw` or Windows Firewall blocking `8080/tcp` and `8888/udp`.
  - `get_local_ip()` picking Docker bridge IPs (`172.17.0.1`, `172.18.0.1`) over real LAN IP (`192.168.x.x`).
  - Linux Wi-Fi `no IR` restriction forcing PC Hotspot onto 2.4 GHz (`~6–7 MB/s` cap).
- **Guard / Fix:**
  - `guturgu_server.py`: ignore `172.16–31.x.x` / `169.254.x.x` in `get_local_ip()`.
  - `start_server.sh` & `start_server_windows.bat`: check/allow `8080/tcp` & `8888/udp` in firewall.
  - `ClientActivity.kt`: show 3-step troubleshooting dialog on connection failure.
  - `DeviceUtils.warnIf24GhzWifiOnce()`: show 2.4 GHz → 5 GHz suggestion **only after** Client successfully connects (`MainActivity.onResume()`).

## 7. Private Space `file://` Extension & Viewer Bug
- **Symptom:** Files moved from Files Workspace to Private Space saved as `private_<timestamp>` without extension (shield `FILE` icon, system share sheet on tap).
- **Root Cause:** `PrivateFolderManager.resolveDisplayName()` and `resolveFileSize()` only queried `ContentResolver` and ignored `uri.scheme == "file"`.
- **Guard / Fix:** Always check `uri.scheme == "file"` first in `resolveDisplayName()` and `resolveFileSize()`.

## 8. Files Workspace Folder Rename/Delete & Back Button
- **Symptom:** Workspace folders couldn't be renamed/deleted; pressing Back inside a subfolder jumped straight to Gallery.
- **Guard / Fix:**
  - Handle `folder.viewUrl.startsWith("workspace://")` in `MainActivity.showInlineFolderMoreMenu()` and `deleteLocalFiles()`.
  - Check `isInsideWorkspaceSub` in `MainActivity.onBackPressed()` **before** `currentFilter == "files"`.

## 9. Core Reliability Fixes (ChatGPT Audit)
- `VideoOptimizer.kt`: `VideoIdentity` cache key (`uri|name|size|lastModified`), exclude `activeTempFilePath` from temp cleanup, shared `workerLock` for queue/worker exit, `ProcessOutcome` retry (`FAILED`/`CANCELLED` removes key), `finalizeTempFile` only increments `completedCount` on rename success, async deduplicated `getStatusForFileAsync()`.
- `PdfConverterHelper.kt`: `computeRenderDimensions()` caps scale at `2.0f`, allows `< 1.0f`, enforces `MAX_BITMAP_MEMORY_BYTES` (`16 MB`) in `Long`.
- `LocalMediaScanner.kt`: enforce `MAX_SCAN_RESULTS = 3000` inside cursor loop and subdirectory traversal.
- `SessionManager.kt` / `PhoneHttpServer.kt` / `ClientActivity.kt`: strict `MAX_CONNECTED_DEVICES = 10` without evicting active clients; reject 11th with HTTP `503 SERVER_LIMIT_REACHED` (`"Server Full"` dialog).
- `app/build.gradle.kts`: unique variant+ABI APK naming (`guturgu-v${variant.versionName}-${variant.name}${abiPart}.apk`).

---

## Pre-Change Verification Rule
1. Never change `wbufsize`, upload `offset` handling, or `PhotoBitmapLoader` thread separation without testing both upload/resume and photo open alongside large MKVs.
2. Always compile (`:app:compilePhoneDebugKotlin`) and run unit tests (`:app:testPhoneDebugUnitTest`) after functional changes.
3. For PC server changes, run `.venv/bin/python -m py_compile guturgu_server.py` and remind user to restart `Gutur Gu Server`.
