#!/usr/bin/env python3
"""
Gutur Gu Desktop Server (Cross-Platform: Windows, macOS, Linux)
Single-file stdlib HTTP + UDP Discovery server compatible with the Gutur Gu Android app.
Only optional external dependency: qrcode (pip install qrcode)
"""

import argparse
import hashlib
import hmac
import json
import mimetypes
import os
import random
import re
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Dict, List, Optional, Set, Tuple
from urllib.parse import parse_qs, quote, unquote, urlparse

try:
    import qrcode
    HAS_QRCODE = True
except ImportError:
    HAS_QRCODE = False

def _find_ffmpeg() -> Optional[str]:
    exe = shutil.which("ffmpeg")
    if exe:
        return exe
    try:
        import imageio_ffmpeg
        return imageio_ffmpeg.get_ffmpeg_exe()
    except Exception:
        return None

FFMPEG_EXE = _find_ffmpeg()
THUMB_CACHE_DIR = Path(tempfile.gettempdir()) / "guturgu_thumbs"


VIDEO_EXTS = {"mp4", "mkv", "mov", "avi", "webm", "m4v", "ts", "flv", "wmv", "3gp"}
IMAGE_EXTS = {"jpg", "jpeg", "png", "gif", "webp", "heic", "bmp", "svg"}
AUDIO_EXTS = {"mp3", "flac", "wav", "m4a", "ogg", "aac", "opus"}
DOC_EXTS = {"pdf", "txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv", "md", "epub"}
ARCHIVE_EXTS = {"zip", "rar", "7z", "tar", "gz"}

EXTRA_MIME_TYPES = {
    ".mp4": "video/mp4",
    ".mkv": "video/x-matroska",
    ".webm": "video/webm",
    ".avi": "video/x-msvideo",
    ".mov": "video/quicktime",
    ".m4v": "video/mp4",
    ".ts": "video/mp2t",
    ".mp3": "audio/mpeg",
    ".flac": "audio/flac",
    ".m4a": "audio/mp4",
    ".ogg": "audio/ogg",
    ".webp": "image/webp",
    ".heic": "image/heic",
    ".apk": "application/vnd.android.package-archive",
}


def kind_of(filename: str) -> str:
    ext = Path(filename).suffix.lstrip(".").lower()
    if ext in VIDEO_EXTS:
        return "video"
    if ext in IMAGE_EXTS:
        return "image"
    if ext in AUDIO_EXTS:
        return "audio"
    if ext == "apk":
        return "apk"
    if ext in DOC_EXTS:
        return "doc"
    if ext in ARCHIVE_EXTS:
        return "archive"
    return "other"


def category_of(kind: str) -> str:
    return {
        "video": "Videos",
        "image": "Photos",
        "audio": "Music",
        "apk": "APKs",
        "doc": "Documents",
        "archive": "Archives",
    }.get(kind, "Others")


def format_bytes(size: int) -> str:
    if size < 1024:
        return f"{size} B"
    value = float(size)
    for unit in ("KB", "MB", "GB", "TB"):
        value /= 1024.0
        if value < 1024.0 or unit == "TB":
            return f"{value:.1f} {unit}"
    return f"{size} B"


def get_mime_type(path: Path) -> str:
    ext = path.suffix.lower()
    if ext in EXTRA_MIME_TYPES:
        return EXTRA_MIME_TYPES[ext]
    mime, _ = mimetypes.guess_type(str(path))
    return mime or "application/octet-stream"


def get_local_ip() -> str:
    """Cross-platform local IP detection (prefers hotspot gateways if present)."""
    candidates: List[str] = []
    try:
        hostname = socket.gethostname()
        for info in socket.getaddrinfo(hostname, None, socket.AF_INET):
            ip = info[4][0]
            if ip and not ip.startswith("127."):
                candidates.append(ip)
    except Exception:
        pass

    # Prefer common hotspot gateway IPs (.1 on private subnets)
    for ip in candidates:
        if ip.endswith(".1") and (
            ip.startswith("192.168.") or ip.startswith("10.") or ip.startswith("172.")
        ):
            return ip

    try:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.connect(("8.8.8.8", 80))
        ip = sock.getsockname()[0]
        sock.close()
        if ip and not ip.startswith("127."):
            return ip
    except Exception:
        pass

    for ip in candidates:
        if ip.startswith("192.168.") or ip.startswith("10."):
            return ip
    return candidates[0] if candidates else "127.0.0.1"


def safe_path(folder_root: Path, requested: str) -> Path:
    """Resolve requested path and strictly enforce it stays inside folder_root."""
    root_resolved = folder_root.resolve()
    rel = unquote(requested).lstrip("/\\")
    target = (root_resolved / rel).resolve()
    try:
        is_inside = target.is_relative_to(root_resolved)
    except AttributeError:
        # Python 3.8 compatibility fallback
        try:
            target.relative_to(root_resolved)
            is_inside = True
        except ValueError:
            is_inside = False
    if not is_inside:
        raise PermissionError("Path traversal blocked")
    return target


class ServerState:
    def __init__(
        self,
        folder_root: Path,
        pin: str,
        http_port: int,
        udp_port: int,
        host_ip: str,
        session_mode: str,
        duration_min: int,
        idle_timeout_min: int,
    ):
        self.folder_root = folder_root.resolve()
        self.pin = pin
        self.http_port = http_port
        self.udp_port = udp_port
        self.host_ip = host_ip
        self.session_mode = session_mode  # timed | indefinite | idle
        self.duration_ms = duration_min * 60 * 1000
        self.idle_timeout_ms = idle_timeout_min * 60 * 1000
        self.started_at = time.time()
        self.last_activity = time.time()
        self.lock = threading.Lock()
        self.stop_event = threading.Event()
        self.expired = False

        # Playback progress store: file_key -> (position_ms, duration_ms)
        self.playback: Dict[str, Tuple[int, int]] = {}
        # Connected/verified clients
        self.verified_ips: Set[str] = set()
        self.client_last_seen: Dict[str, float] = {}
        self.extend_rate_limit: Dict[str, float] = {}
        # Live throughput stats
        self.bytes_sent = 0
        self.bytes_received = 0
        self.last_stat_time = time.time()
        self.up_bps = 0.0
        self.down_bps = 0.0

    def record_activity(self, client_ip: str):
        now = time.time()
        with self.lock:
            self.last_activity = now
            if client_ip and client_ip != "127.0.0.1":
                self.client_last_seen[client_ip] = now

    def mark_verified(self, client_ip: str):
        with self.lock:
            if client_ip:
                self.verified_ips.add(client_ip)
                self.client_last_seen[client_ip] = time.time()
            self.last_activity = time.time()

    def is_ip_verified(self, client_ip: str) -> bool:
        with self.lock:
            return client_ip in self.verified_ips

    def get_connected_count(self) -> int:
        cutoff = time.time() - 90.0
        with self.lock:
            stale = [ip for ip, ts in self.client_last_seen.items() if ts < cutoff]
            for ip in stale:
                del self.client_last_seen[ip]
            return len(self.client_last_seen)

    def get_remaining_ms(self) -> int:
        now = time.time()
        with self.lock:
            if self.session_mode == "indefinite":
                return -1
            if self.session_mode == "timed":
                elapsed_ms = int((now - self.started_at) * 1000)
                return max(0, self.duration_ms - elapsed_ms)
            # idle mode
            idle_ms = int((now - self.last_activity) * 1000)
            return max(0, self.idle_timeout_ms - idle_ms)

    def get_remaining_formatted(self) -> str:
        rem_ms = self.get_remaining_ms()
        if rem_ms < 0:
            return "∞"
        total_sec = rem_ms // 1000
        hrs = total_sec // 3600
        mins = (total_sec % 3600) // 60
        secs = total_sec % 60
        if hrs > 0:
            return f"{hrs}:{mins:02d}:{secs:02d}"
        return f"{mins:02d}:{secs:02d}"

    def request_extension(self, client_ip: str, extra_ms: int = 15 * 60 * 1000) -> Tuple[bool, int]:
        now = time.time()
        with self.lock:
            last_req = self.extend_rate_limit.get(client_ip, 0.0)
            elapsed = now - last_req
            if elapsed < 300.0:
                retry_ms = int((300.0 - elapsed) * 1000)
                return False, retry_ms
            self.extend_rate_limit[client_ip] = now
            if self.session_mode == "timed":
                self.duration_ms += extra_ms
            elif self.session_mode == "idle":
                self.last_activity = now
        return True, self.get_remaining_ms()

    def add_bytes(self, sent: int = 0, received: int = 0):
        with self.lock:
            self.bytes_sent += sent
            self.bytes_received += received


def udp_discovery_loop(state: ServerState):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
    sock.bind(("0.0.0.0", state.udp_port))
    sock.settimeout(1.0)

    while not state.stop_event.is_set():
        try:
            data, addr = sock.recvfrom(1024)
            if data.strip() == b"GUTURGU_DISCOVER":
                ip = None
                try:
                    tmp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                    tmp.connect((addr[0], 1))
                    ip = tmp.getsockname()[0]
                    tmp.close()
                except Exception:
                    ip = None
                if not ip or ip == "127.0.0.1":
                    ip = get_local_ip()
                if ip == "127.0.0.1":
                    ip = state.host_ip
                response = f"GUTURGU_HERE:{ip}:{state.http_port}".encode("utf-8")
                sock.sendto(response, addr)
        except socket.timeout:
            continue
        except Exception:
            if state.stop_event.is_set():
                break
    try:
        sock.close()
    except Exception:
        pass


class GuturGuHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_state: ServerState = None  # injected by factory

    def log_message(self, format, *args):
        # Keep terminal clean for the live status bar
        pass

    def _send_cors_headers(self):
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, HEAD, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type, X-Session-Pin, Range")

    def _send_json(self, status_code: int, payload: dict):
        data = json.dumps(payload).encode("utf-8")
        self.send_response(status_code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self._send_cors_headers()
        self.end_headers()
        self.wfile.write(data)

    def _send_text(self, status_code: int, text: str, content_type: str = "text/plain; charset=utf-8"):
        data = text.encode("utf-8")
        self.send_response(status_code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self._send_cors_headers()
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def _read_json_body(self) -> dict:
        length = int(self.headers.get("Content-Length", "0") or "0")
        if length <= 0 or length > 1024 * 1024:
            return {}
        raw = self.rfile.read(length)
        try:
            return json.loads(raw.decode("utf-8"))
        except Exception:
            return {}

    def _check_auth(self) -> bool:
        state = self.server_state
        client_ip = self.client_address[0]
        header_pin = self.headers.get("X-Session-Pin")
        if header_pin is not None:
            if hmac.compare_digest(header_pin.strip(), state.pin):
                state.mark_verified(client_ip)
                return True
            self._send_json(401, {"error": "invalid_pin"})
            return False
        if state.is_ip_verified(client_ip):
            state.record_activity(client_ip)
            return True
        self._send_json(401, {"error": "invalid_pin"})
        return False

    def do_OPTIONS(self):
        self.send_response(200)
        self.send_header("Content-Length", "0")
        self._send_cors_headers()
        self.end_headers()

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        state = self.server_state
        parsed = urlparse(self.path)
        path = unquote(parsed.path)
        query = parse_qs(parsed.query)

        if path == "/" or path == "/index.html":
            files = self._collect_files(state.folder_root)
            html = (
                "<!DOCTYPE html><html><body style='background:#121212;color:#fff;"
                "font-family:sans-serif;text-align:center;padding:40px;'>"
                f"<h2>Gutur Gu PC Server</h2><p>{len(files)} files shared. "
                "Connect using the Gutur Gu Android app.</p></body></html>"
            )
            self._send_text(200, html, "text/html; charset=utf-8")
            return

        if not self._check_auth():
            return

        if path == "/api/info":
            files = self._collect_files(state.folder_root)
            total_size = sum(f.stat().st_size for f in files if f.exists())
            self._send_json(200, {
                "server": "pc-python",
                "name": "GuturGu-PC",
                "hostname": socket.gethostname(),
                "hostnameUrl": f"http://{state.host_ip}:{state.http_port}",
                "totalFiles": len(files),
                "totalStorageUsed": format_bytes(total_size),
            })
            return

        if path == "/api/app/latest":
            v = self._read_version_info()
            if v.get("available"):
                self._send_json(200, {
                    "hasUpdate": True,
                    "version": v["versionName"],
                    "versionCode": v["versionCode"],
                    "filename": "HomeHub.apk",
                    "sizeBytes": v["apkSize"],
                    "formattedSize": format_bytes(v["apkSize"]),
                    "downloadUrl": v["apkUrl"],
                })
            else:
                self._send_json(200, {"hasUpdate": False})
            return

        if path == "/api/version":
            self._send_json(200, self._read_version_info())
            return

        if path == "/api/session/status":
            self._send_json(200, {
                "mode": state.session_mode.upper(),
                "active": not state.stop_event.is_set(),
                "remainingMs": state.get_remaining_ms(),
                "remainingFormatted": state.get_remaining_formatted(),
                "connectedDevices": state.get_connected_count(),
                "uptime": int(time.time() - state.started_at),
            })
            return

        if path == "/api/files":
            sub = query.get("path", ["/"])[0]
            try:
                target_dir = safe_path(state.folder_root, sub)
                if not target_dir.is_dir():
                    self._send_json(404, {"error": "Directory not found"})
                    return
            except PermissionError:
                self._send_json(403, {"error": "Access denied"})
                return

            items = []
            entries = sorted(
                target_dir.iterdir(),
                key=lambda p: p.stat().st_mtime if p.exists() else 0,
                reverse=True,
            )
            for entry in entries:
                if entry.name.startswith(".") or not entry.is_file():
                    continue
                try:
                    resolved = entry.resolve()
                    resolved.relative_to(state.folder_root)
                except Exception:
                    continue
                st = entry.stat()
                kind = kind_of(entry.name)
                cat = category_of(kind)
                rel_path = "/" + entry.relative_to(state.folder_root).as_posix()
                enc_rel = quote(rel_path.lstrip("/"), safe="/")
                thumb_url = f"/thumb/{enc_rel}" if kind in ("image", "video") else ""
                with state.lock:
                    pos_ms, dur_ms = state.playback.get(rel_path, (0, 0))
                    if pos_ms == 0:
                        pos_ms, dur_ms = state.playback.get(f"/files/{cat}/{entry.name}", (0, 0))
                items.append({
                    "name": entry.name,
                    "path": rel_path,
                    "category": cat,
                    "kind": kind,
                    "type": kind,
                    "size": st.st_size,
                    "sizeBytes": st.st_size,
                    "formattedSize": format_bytes(st.st_size),
                    "mtime": int(st.st_mtime),
                    "modifiedTime": int(st.st_mtime * 1000),
                    "extension": entry.suffix.lstrip("."),
                    "thumbnail": thumb_url,
                    "thumbUrl": thumb_url,
                    "downloadUrl": f"/download/{enc_rel}",
                    "viewUrl": f"/stream/{enc_rel}",
                    "streamUrl": f"/stream/{enc_rel}",
                    "resumePositionMs": pos_ms,
                    "resumeDurationMs": dur_ms,
                })
            self._send_json(200, {"path": sub, "files": items})
            return

        if path == "/api/playback/position":
            file_key = query.get("file", [""])[0]
            with state.lock:
                pos_ms, _ = state.playback.get(file_key, (0, 0))
            self._send_json(200, {"file": file_key, "positionMs": pos_ms})
            return

        if path.startswith("/stream/"):
            rel = path[len("/stream/"):]
            self._serve_file(rel, as_download=False)
            return

        if path.startswith("/download/"):
            rel = path[len("/download/"):]
            self._serve_file(rel, as_download=True)
            return

        if path.startswith("/files/"):
            # PhoneHttpServer compatibility: /files/<category>/<filename>
            is_dl = query.get("download", ["0"])[0] == "1"
            parts = path[len("/files/"):].split("/", 1)
            rel = parts[1] if len(parts) == 2 else parts[0]
            # Try direct relative path first, fallback to filename search
            try:
                candidate = safe_path(state.folder_root, path[len("/files/"):])
                if candidate.is_file():
                    self._serve_resolved_file(candidate, as_download=is_dl)
                    return
            except PermissionError:
                self._send_json(403, {"error": "Access denied"})
                return
            self._serve_file(rel, as_download=is_dl)
            return

        if path.startswith("/thumb/"):
            rel = path[len("/thumb/"):]
            try:
                target = safe_path(state.folder_root, rel)
            except PermissionError:
                self._send_json(403, {"error": "Access denied"})
                return
            if not target.is_file():
                self._send_json(404, {"error": "Thumbnail not available"})
                return
            kind = kind_of(target.name)
            if kind == "image":
                self._serve_resolved_file(target, as_download=False)
                return
            if kind == "video":
                thumb_file = self._get_or_create_video_thumb(target)
                if thumb_file and thumb_file.is_file():
                    self._serve_resolved_file(thumb_file, as_download=False)
                    return
            self._send_json(404, {"error": "Thumbnail not available"})
            return

        self._send_json(404, {"error": "Not found"})

    def do_POST(self):
        state = self.server_state
        parsed = urlparse(self.path)
        path = unquote(parsed.path)
        client_ip = self.client_address[0]

        if path == "/api/session/verify":
            body = self._read_json_body()
            if state.expired or state.stop_event.is_set():
                self._send_json(503, {"error": "server_offline"})
                return
            header_pin = (self.headers.get("X-Session-Pin") or str(body.get("pin") or "")).strip()
            if hmac.compare_digest(header_pin, state.pin):
                state.mark_verified(client_ip)
                files = self._collect_files(state.folder_root)
                v = self._read_version_info()
                self._send_json(200, {
                    "serverName": "GuturGu-PC",
                    "mode": state.session_mode.upper(),
                    "remainingMs": state.get_remaining_ms(),
                    "remainingFormatted": state.get_remaining_formatted(),
                    "hostIp": state.host_ip,
                    "fileCount": len(files),
                    "serverVersionCode": v.get("versionCode", 0),
                    "serverVersionName": v.get("versionName", ""),
                })
            else:
                self._send_json(401, {"error": "invalid_pin"})
            return

        if path in ("/upload", "/api/upload"):
            if not self._check_auth():
                self.close_connection = True
                return
            self._handle_upload()
            return

        if not self._check_auth():
            self._read_json_body()
            return

        if path == "/api/session/ping":
            self._read_json_body()
            state.record_activity(client_ip)
            self._send_json(200, {
                "ok": True,
                "mode": state.session_mode.lower(),
                "remainingMs": state.get_remaining_ms(),
                "remainingFormatted": state.get_remaining_formatted(),
            })
            return

        if path == "/api/session/extend-request":
            self._read_json_body()
            ok, val = state.request_extension(client_ip)
            if ok:
                self._send_json(200, {
                    "ok": True,
                    "newRemainingMs": val,
                    "message": "Session extended by +15 min",
                })
            else:
                cooldown_sec = max(1, val // 1000)
                self._send_json(429, {
                    "ok": False,
                    "error": "rate_limited",
                    "retryAfterMs": val,
                    "cooldownSec": cooldown_sec,
                    "message": f"Rate limited. Try again in {cooldown_sec}s",
                })
            return

        if path == "/api/playback/start":
            body = self._read_json_body()
            file_key = body.get("file", "")
            pos_ms = int(body.get("positionMs", 0) or 0)
            if file_key and pos_ms > 0:
                with state.lock:
                    _, old_dur = state.playback.get(file_key, (0, 0))
                    state.playback[file_key] = (pos_ms, old_dur)
            self._send_json(200, {"ok": True})
            return

        if path == "/api/playback/progress":
            body = self._read_json_body()
            file_key = body.get("file", "")
            pos_ms = int(body.get("positionMs", 0) or 0)
            dur_ms = int(body.get("durationMs", 0) or 0)
            if file_key and pos_ms >= 0:
                with state.lock:
                    _, old_dur = state.playback.get(file_key, (0, 0))
                    state.playback[file_key] = (pos_ms, dur_ms if dur_ms > 0 else old_dur)
            self._send_json(200, {"ok": True})
            return

        if path == "/api/playback/stop":
            body = self._read_json_body()
            file_key = body.get("file", "")
            pos_ms = int(body.get("positionMs", 0) or 0)
            dur_ms = int(body.get("durationMs", 0) or 0)
            if file_key and pos_ms >= 0:
                with state.lock:
                    _, old_dur = state.playback.get(file_key, (0, 0))
                    state.playback[file_key] = (pos_ms, dur_ms if dur_ms > 0 else old_dur)
            self._send_json(200, {"ok": True})
            return

        if path == "/api/upload/cancel":
            self._read_json_body()
            self._send_json(200, {"success": True, "message": "Cancelled"})
            return

        self._read_json_body()
        self._send_json(404, {"error": "Not found"})

    def _get_or_create_video_thumb(self, target: Path) -> Optional[Path]:
        if not FFMPEG_EXE:
            return None
        try:
            st = target.stat()
            key = hashlib.md5(f"{target}:{st.st_mtime_ns}:{st.st_size}".encode("utf-8")).hexdigest()
            THUMB_CACHE_DIR.mkdir(parents=True, exist_ok=True)
            out_path = THUMB_CACHE_DIR / f"{key}.jpg"
            if out_path.is_file() and out_path.stat().st_size > 0:
                return out_path
            tmp_path = THUMB_CACHE_DIR / f"{key}.tmp.jpg"
            for seek in ("00:00:02", "00:00:00"):
                proc = subprocess.run(
                    [
                        FFMPEG_EXE, "-y", "-loglevel", "error",
                        "-ss", seek, "-i", str(target),
                        "-vframes", "1", "-vf", "scale=480:-2", "-q:v", "4",
                        str(tmp_path),
                    ],
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                    timeout=10,
                )
                if proc.returncode == 0 and tmp_path.is_file() and tmp_path.stat().st_size > 0:
                    tmp_path.replace(out_path)
                    return out_path
            tmp_path.unlink(missing_ok=True)
        except Exception:
            pass
        return None

    def _read_version_info(self) -> dict:
        root = self.server_state.folder_root
        for base in (root / "APKs", root):
            apk = base / "HomeHub.apk"
            vjson = base / "version.json"
            if apk.is_file():
                v_code = 0
                v_name = ""
                notes = "Update available"
                if vjson.is_file():
                    try:
                        data = json.loads(vjson.read_text(encoding="utf-8"))
                        v_code = int(data.get("versionCode", 0))
                        v_name = str(data.get("versionName") or data.get("version") or "")
                        notes = str(data.get("releaseNotes", notes))
                    except Exception:
                        pass
                rel = "/" + apk.relative_to(root).as_posix()
                return {
                    "available": True,
                    "versionCode": v_code,
                    "versionName": v_name,
                    "apkSize": apk.stat().st_size,
                    "formattedSize": format_bytes(apk.stat().st_size),
                    "apkUrl": f"/download{rel}",
                    "releaseNotes": notes,
                }
        return {"available": False, "versionCode": 0}

    def _collect_files(self, root: Path) -> List[Path]:
        result: List[Path] = []
        try:
            for item in root.iterdir():
                if not item.name.startswith(".") and item.is_file():
                    result.append(item)
        except Exception:
            pass
        return result

    def _serve_file(self, rel: str, as_download: bool):
        try:
            target = safe_path(self.server_state.folder_root, rel)
        except PermissionError:
            self._send_json(403, {"error": "Access denied"})
            return
        if not target.is_file():
            self._send_json(404, {"error": "File not found"})
            return
        self._serve_resolved_file(target, as_download=as_download)

    def _serve_resolved_file(self, target: Path, as_download: bool):
        total_size = target.stat().st_size
        mime_type = "application/octet-stream" if as_download else get_mime_type(target)
        range_header = self.headers.get("Range")

        start = 0
        end = total_size - 1
        status_code = 200

        if range_header and range_header.startswith("bytes="):
            spec = range_header[6:].strip()
            if "-" in spec:
                s_part, e_part = spec.split("-", 1)
                if s_part:
                    start = int(s_part)
                if e_part:
                    end = min(int(e_part), total_size - 1)
                elif not s_part:
                    start = max(0, total_size - int(e_part))
            if start > end or start >= total_size:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{total_size}")
                self._send_cors_headers()
                self.end_headers()
                return
            status_code = 206

        length = max(0, end - start + 1)
        self.send_response(status_code)
        self.send_header("Content-Type", mime_type)
        self.send_header("Content-Length", str(length))
        self.send_header("Accept-Ranges", "bytes")
        if status_code == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{total_size}")
        if as_download:
            self.send_header("Content-Disposition", f'attachment; filename="{target.name}"')
        self._send_cors_headers()
        self.end_headers()

        if self.command == "HEAD":
            return

        chunk_size = 64 * 1024
        remaining = length
        try:
            with target.open("rb") as f:
                f.seek(start)
                while remaining > 0 and not self.server_state.stop_event.is_set():
                    buf = f.read(min(chunk_size, remaining))
                    if not buf:
                        break
                    self.wfile.write(buf)
                    remaining -= len(buf)
                    self.server_state.add_bytes(sent=len(buf))
        except (BrokenPipeError, ConnectionResetError, OSError):
            pass

    def _handle_upload(self):
        content_type = self.headers.get("Content-Type", "")
        match = re.search(r'boundary=([^;\s]+)', content_type)
        if "multipart/form-data" not in content_type or not match:
            self._send_json(400, {"error": "Expected multipart/form-data with boundary"})
            return

        boundary = match.group(1).strip('"\'')
        delim = ("\r\n--" + boundary).encode("latin-1")
        delim_len = len(delim)

        try:
            content_length = int(self.headers.get("Content-Length", "0") or "0")
        except ValueError:
            content_length = 0

        # Read part headers until \r\n\r\n
        part_header = bytearray()
        bytes_read_from_req = 0
        while True:
            b = self.rfile.read(1)
            if not b:
                break
            bytes_read_from_req += 1
            part_header.extend(b)
            if part_header.endswith(b"\r\n\r\n") or len(part_header) > 32768:
                break

        header_text = part_header.decode("utf-8", errors="replace")
        fname_match = re.search(r'filename=["\']?([^"\';\r\n]+)["\']?', header_text)
        raw_name = fname_match.group(1).strip() if fname_match else f"upload_{int(time.time())}"
        clean_name = Path(raw_name).name.replace(":", "_").replace("/", "_")

        dest_dir = self.server_state.folder_root
        dest_file = dest_dir / clean_name
        stem = dest_file.stem
        suffix = dest_file.suffix
        idx = 1
        while dest_file.exists():
            dest_file = dest_dir / f"{stem}_{idx}{suffix}"
            idx += 1

        buf_size = 64 * 1024
        buf = bytearray()
        total_written = 0

        with dest_file.open("wb") as out:
            while True:
                to_read = buf_size
                if content_length > 0:
                    remaining_req = content_length - bytes_read_from_req
                    if remaining_req <= 0:
                        if buf:
                            out.write(buf)
                            total_written += len(buf)
                        break
                    to_read = min(to_read, remaining_req)

                chunk = self.rfile.read(to_read)
                if not chunk:
                    if buf:
                        out.write(buf)
                        total_written += len(buf)
                    break

                bytes_read_from_req += len(chunk)
                buf.extend(chunk)

                match_idx = buf.find(delim)
                if match_idx >= 0:
                    if match_idx > 0:
                        out.write(buf[:match_idx])
                        total_written += match_idx
                        self.server_state.add_bytes(received=match_idx)
                    # Drain any trailing boundary bytes
                    while content_length > 0 and bytes_read_from_req < content_length:
                        rem = self.rfile.read(min(4096, content_length - bytes_read_from_req))
                        if not rem:
                            break
                        bytes_read_from_req += len(rem)
                    break

                if len(buf) > delim_len:
                    safe_len = len(buf) - delim_len
                    out.write(buf[:safe_len])
                    total_written += safe_len
                    self.server_state.add_bytes(received=safe_len)
                    del buf[:safe_len]

        rel_saved = "/" + dest_file.relative_to(self.server_state.folder_root).as_posix()
        self._send_json(200, {
            "ok": True,
            "success": True,
            "savedAs": rel_saved,
            "size": total_written,
            "message": f"Uploaded {dest_file.name}",
        })


def print_banner(state: ServerState, no_qr: bool):
    files = []
    total_size = 0
    for f in state.folder_root.iterdir():
        if not f.name.startswith(".") and f.is_file():
            files.append(f)
            total_size += f.stat().st_size

    pin_spaced = " ".join(state.pin)
    print("=" * 60)
    print("  Gutur Gu PC Server (Cross-Platform)")
    print("=" * 60)
    print(f"  Folder:    {state.folder_root} ({len(files)} files, {format_bytes(total_size)})")
    print(f"  IP:        {state.host_ip}")
    print(f"  HTTP Port: {state.http_port}")
    print(f"  UDP Port:  {state.udp_port}")
    print(f"  PIN:       {pin_spaced}")
    print(f"  Mode:      {state.session_mode}")
    print("-" * 60)

    connect_uri = (
        f"guturgu://connect?ip={state.host_ip}&port={state.http_port}"
        f"&pin={state.pin}&name=GuturGu-PC"
    )
    if not no_qr:
        if HAS_QRCODE:
            qr = qrcode.QRCode(border=1)
            qr.add_data(connect_uri)
            qr.make(fit=True)
            qr.print_ascii(invert=True)
            png_path = Path.cwd() / "guturgu_connect.png"
            try:
                qr.make_image(fill_color="black", back_color="white").save(png_path)
                print(f"  QR PNG saved: {png_path}")
            except Exception:
                pass
        else:
            print("  (Install qrcode for QR display: pip install qrcode)")

    print("  Scan QR from phone app OR enter PIN manually")
    print("  Press Ctrl+C to stop")
    print("=" * 60)


def status_monitor_loop(state: ServerState, httpd: ThreadingHTTPServer):
    while not state.stop_event.is_set():
        time.sleep(1.0)
        rem_ms = state.get_remaining_ms()
        now = time.time()
        with state.lock:
            dt = max(0.5, now - state.last_stat_time)
            up_bps = state.bytes_sent / dt
            down_bps = state.bytes_received / dt
            state.bytes_sent = 0
            state.bytes_received = 0
            state.last_stat_time = now

        clients = state.get_connected_count()
        rem_str = state.get_remaining_formatted()
        line = (
            f"\r[LIVE] Timer: {rem_str} | Clients: {clients} | "
            f"Out: {format_bytes(int(up_bps))}/s | In: {format_bytes(int(down_bps))}/s   "
        )
        try:
            sys.stdout.write(line)
            sys.stdout.flush()
        except Exception:
            pass

        if rem_ms == 0:
            state.expired = True
            print("\nSession expired, shutting down...")
            state.stop_event.set()
            threading.Thread(target=httpd.shutdown, daemon=True).start()
            break


def main():
    if hasattr(sys.stdout, "reconfigure"):
        try:
            sys.stdout.reconfigure(encoding="utf-8")
        except Exception:
            pass

    parser = argparse.ArgumentParser(description="Gutur Gu Cross-Platform PC Server")
    parser.add_argument("--folder", required=True, help="Folder path to share")
    parser.add_argument("--pin", default=None, help="4-digit PIN (default: random)")
    parser.add_argument("--port", type=int, default=8080, help="HTTP port (default: 8080)")
    parser.add_argument("--udp-port", type=int, default=8888, help="UDP discovery port (default: 8888)")
    parser.add_argument(
        "--session-mode",
        choices=["timed", "indefinite", "idle"],
        default="indefinite",
        help="Session duration mode",
    )
    parser.add_argument("--duration", type=int, default=30, help="Duration in minutes for timed mode")
    parser.add_argument("--idle-timeout", type=int, default=10, help="Idle timeout in minutes")
    parser.add_argument("--bind", default="0.0.0.0", help="Bind address (default: 0.0.0.0)")
    parser.add_argument("--no-qr", action="store_true", help="Skip QR code display")
    args = parser.parse_args()

    folder = Path(args.folder).expanduser()
    if not folder.exists() or not folder.is_dir():
        print(f"Error: Folder does not exist or is not a directory: {folder}", file=sys.stderr)
        sys.exit(1)

    pin = args.pin.strip() if args.pin else str(random.randint(1000, 9999))
    if not (pin.isdigit() and len(pin) == 4):
        print("Error: --pin must be a 4-digit number", file=sys.stderr)
        sys.exit(1)

    host_ip = get_local_ip()
    state = ServerState(
        folder_root=folder,
        pin=pin,
        http_port=args.port,
        udp_port=args.udp_port,
        host_ip=host_ip,
        session_mode=args.session_mode,
        duration_min=args.duration,
        idle_timeout_min=args.idle_timeout,
    )

    class BoundHandler(GuturGuHandler):
        server_state = state

    ThreadingHTTPServer.allow_reuse_address = True
    httpd = ThreadingHTTPServer((args.bind, args.port), BoundHandler)

    def shutdown_handler(signum, frame):
        if not state.stop_event.is_set():
            print("\nShutting down...")
            state.stop_event.set()
            threading.Thread(target=httpd.shutdown, daemon=True).start()

    signal.signal(signal.SIGINT, shutdown_handler)
    if hasattr(signal, "SIGTERM"):
        signal.signal(signal.SIGTERM, shutdown_handler)

    print_banner(state, args.no_qr)

    udp_thread = threading.Thread(target=udp_discovery_loop, args=(state,), daemon=True)
    udp_thread.start()

    monitor_thread = threading.Thread(target=status_monitor_loop, args=(state, httpd), daemon=True)
    monitor_thread.start()

    try:
        httpd.serve_forever()
    finally:
        state.stop_event.set()
        httpd.server_close()
        print("\nServer stopped.")


if __name__ == "__main__":
    main()
