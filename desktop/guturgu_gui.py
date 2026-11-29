#!/usr/bin/env python3
"""
Gutur Gu Desktop GUI (Cross-Platform: Windows, macOS, Linux)
Simple Tkinter GUI wrapping guturgu_server.py with live QR code, PIN, and stats.
"""

import random
import subprocess
import sys
import threading
import tkinter as tk
from pathlib import Path
from tkinter import filedialog, messagebox
from typing import Optional

import guturgu_server as srv

try:
    import qrcode
    from PIL import Image, ImageTk
    HAS_QR_IMAGE = True
except Exception:
    HAS_QR_IMAGE = False


LAST_FOLDER_FILE = Path.home() / ".guturgu_last_folder"


class GuturGuGuiApp:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("Gutur Gu PC Server")
        self.root.geometry("460x660")
        self.root.minsize(420, 620)
        self.root.configure(bg="#111318")

        self.state: Optional[srv.ServerState] = None
        self.httpd: Optional[srv.ThreadingHTTPServer] = None
        self.server_thread: Optional[threading.Thread] = None
        self.qr_photo = None

        default_folder = self._load_default_folder()
        self.folder_var = tk.StringVar(value=str(default_folder))
        self.status_var = tk.StringVar(value="Stopped")
        self.pin_var = tk.StringVar(value="- - - -")
        self.url_var = tk.StringVar(value="Not running")
        self.stats_var = tk.StringVar(value="Clients: 0  |  Out: 0 B/s  |  In: 0 B/s")

        self._build_ui()
        self.root.protocol("WM_DELETE_WINDOW", self._on_close)

        if default_folder.is_dir():
            self.root.after(200, self.start_server)
        self.root.after(1000, self._poll_stats)

    def _load_default_folder(self) -> Path:
        try:
            if LAST_FOLDER_FILE.is_file():
                saved = Path(LAST_FOLDER_FILE.read_text(encoding="utf-8").strip())
                if saved.is_dir():
                    return saved
        except Exception:
            pass
        videos = Path.home() / "Videos"
        return videos if videos.is_dir() else Path.home()

    def _save_last_folder(self, folder: Path) -> None:
        try:
            LAST_FOLDER_FILE.write_text(str(folder), encoding="utf-8")
        except Exception:
            pass

    def _build_ui(self) -> None:
        bg = "#111318"
        card = "#1B1F27"
        accent = "#2F80ED"
        text = "#F5F7FA"
        muted = "#9AA4B2"

        header = tk.Frame(self.root, bg=bg)
        header.pack(fill="x", padx=20, pady=(18, 10))
        tk.Label(
            header, text="Gutur Gu PC Server", font=("Segoe UI", 18, "bold"),
            fg=text, bg=bg
        ).pack(side="left")
        self.status_badge = tk.Label(
            header, textvariable=self.status_var, font=("Segoe UI", 10, "bold"),
            fg="#FFFFFF", bg="#C0392B", padx=10, pady=3
        )
        self.status_badge.pack(side="right")

        # Folder card
        folder_card = tk.Frame(self.root, bg=card, padx=14, pady=12)
        folder_card.pack(fill="x", padx=20, pady=6)
        tk.Label(
            folder_card, text="Shared Folder", font=("Segoe UI", 9, "bold"),
            fg=muted, bg=card
        ).pack(anchor="w")
        row = tk.Frame(folder_card, bg=card)
        row.pack(fill="x", pady=(6, 0))
        tk.Label(
            row, textvariable=self.folder_var, font=("Segoe UI", 10),
            fg=text, bg="#14171D", anchor="w", padx=8, pady=6
        ).pack(side="left", fill="x", expand=True, padx=(0, 8))
        tk.Button(
            row, text="Browse", command=self.browse_folder,
            font=("Segoe UI", 10, "bold"), fg="#FFFFFF", bg=accent,
            activebackground="#2568C4", activeforeground="#FFFFFF",
            relief="flat", padx=12, pady=5, cursor="hand2"
        ).pack(side="right")

        # QR + PIN card
        qr_card = tk.Frame(self.root, bg=card, padx=16, pady=14)
        qr_card.pack(fill="both", expand=True, padx=20, pady=8)

        tk.Label(
            qr_card, text="Scan QR from Gutur Gu App", font=("Segoe UI", 10),
            fg=muted, bg=card
        ).pack()

        self.qr_label = tk.Label(
            qr_card, bg="#FFFFFF", width=230, height=230,
            text="Start server to show QR", fg="#333333", font=("Segoe UI", 10)
        )
        self.qr_label.pack(pady=10)

        tk.Label(
            qr_card, text="MANUAL PIN", font=("Segoe UI", 9, "bold"),
            fg=muted, bg=card
        ).pack()
        tk.Label(
            qr_card, textvariable=self.pin_var, font=("Consolas", 24, "bold"),
            fg="#4ADE80", bg=card
        ).pack(pady=(2, 6))

        url_row = tk.Frame(qr_card, bg=card)
        url_row.pack()
        tk.Label(
            url_row, textvariable=self.url_var, font=("Consolas", 11),
            fg=text, bg=card
        ).pack(side="left", padx=(0, 8))
        tk.Button(
            url_row, text="Copy", command=self.copy_url,
            font=("Segoe UI", 9), fg=text, bg="#2A303C",
            activebackground="#3A4252", activeforeground=text,
            relief="flat", padx=8, pady=2, cursor="hand2"
        ).pack(side="left")

        # Stats
        tk.Label(
            self.root, textvariable=self.stats_var, font=("Segoe UI", 10),
            fg=muted, bg=bg
        ).pack(pady=(4, 8))

        # Action button
        btn_frame = tk.Frame(self.root, bg=bg)
        btn_frame.pack(fill="x", padx=20, pady=(0, 18))
        self.toggle_btn = tk.Button(
            btn_frame, text="Start Server", command=self.toggle_server,
            font=("Segoe UI", 12, "bold"), fg="#FFFFFF", bg="#27AE60",
            activebackground="#219150", activeforeground="#FFFFFF",
            relief="flat", pady=10, cursor="hand2"
        )
        self.toggle_btn.pack(fill="x")

        if sys.platform == "win32":
            tk.Button(
                btn_frame, text="Create Desktop Shortcut & Allow Firewall",
                command=self.setup_windows_shortcut_and_firewall,
                font=("Segoe UI", 9, "bold"), fg=text, bg="#2A303C",
                activebackground="#3A4252", activeforeground=text,
                relief="flat", pady=7, cursor="hand2"
            ).pack(fill="x", pady=(8, 0))

    def browse_folder(self) -> None:
        chosen = filedialog.askdirectory(
            title="Select Folder to Share (Gutur Gu)",
            initialdir=self.folder_var.get() or str(Path.home())
        )
        if not chosen:
            return
        folder = Path(chosen)
        self.folder_var.set(str(folder))
        self._save_last_folder(folder)
        if self.httpd is not None:
            self.stop_server()
            self.start_server()

    def copy_url(self) -> None:
        url = self.url_var.get()
        if url.startswith("http"):
            self.root.clipboard_clear()
            self.root.clipboard_append(url)
            self.stats_var.set(f"Copied: {url}")

    def toggle_server(self) -> None:
        if self.httpd is not None:
            self.stop_server()
        else:
            self.start_server()

    def start_server(self) -> None:
        if self.httpd is not None:
            return
        folder = Path(self.folder_var.get()).expanduser()
        if not folder.is_dir():
            messagebox.showerror("Invalid Folder", f"Folder not found:\n{folder}")
            return

        self._save_last_folder(folder)
        pin = str(random.randint(1000, 9999))
        host_ip = srv.get_local_ip()
        state = srv.ServerState(
            folder_root=folder,
            pin=pin,
            http_port=8080,
            udp_port=8888,
            host_ip=host_ip,
            session_mode="indefinite",
        )

        class BoundHandler(srv.GuturGuHandler):
            server_state = state

        try:
            srv.ThreadingHTTPServer.allow_reuse_address = True
            httpd = srv.ThreadingHTTPServer(("0.0.0.0", 8080), BoundHandler)
        except OSError as exc:
            messagebox.showerror("Port Busy", f"Could not start on port 8080:\n{exc}")
            return

        self.state = state
        self.httpd = httpd

        threading.Thread(target=srv.udp_discovery_loop, args=(state,), daemon=True).start()
        self.server_thread = threading.Thread(target=httpd.serve_forever, daemon=True)
        self.server_thread.start()

        self.status_var.set("Running")
        self.status_badge.configure(bg="#27AE60")
        self.toggle_btn.configure(text="Stop Server", bg="#C0392B", activebackground="#A33024")
        self.pin_var.set(" ".join(pin))
        self.url_var.set(f"http://{host_ip}:8080")
        self._render_qr(f"homehub://{host_ip}:8080?pin={pin}")

    def stop_server(self) -> None:
        if self.state is not None:
            self.state.stop_event.set()
        httpd = self.httpd
        self.httpd = None
        self.state = None
        if httpd is not None:
            threading.Thread(target=lambda: (httpd.shutdown(), httpd.server_close()), daemon=True).start()

        self.status_var.set("Stopped")
        self.status_badge.configure(bg="#C0392B")
        self.toggle_btn.configure(text="Start Server", bg="#27AE60", activebackground="#219150")
        self.pin_var.set("- - - -")
        self.url_var.set("Not running")
        self.qr_photo = None
        self.qr_label.configure(image="", text="Server stopped", width=230, height=230)

    def _render_qr(self, payload: str) -> None:
        if not HAS_QR_IMAGE:
            self.qr_label.configure(image="", text="Install pillow + qrcode\nto view QR", width=30, height=12)
            return
        qr = qrcode.QRCode(border=2, box_size=8)
        qr.add_data(payload)
        qr.make(fit=True)
        img = qr.make_image(fill_color="black", back_color="white").convert("RGB")
        img = img.resize((230, 230), Image.Resampling.NEAREST)
        self.qr_photo = ImageTk.PhotoImage(img)
        self.qr_label.configure(image=self.qr_photo, text="", width=230, height=230)

    def _poll_stats(self) -> None:
        state = self.state
        if state is not None and not state.stop_event.is_set():
            with state.lock:
                now = srv.time.time()
                dt = max(0.5, now - state.last_stat_time)
                up_bps = state.bytes_sent / dt
                down_bps = state.bytes_received / dt
                state.bytes_sent = 0
                state.bytes_received = 0
                state.last_stat_time = now
            clients = state.get_connected_count()
            self.stats_var.set(
                f"Clients: {clients}  |  Out: {srv.format_bytes(int(up_bps))}/s  |  In: {srv.format_bytes(int(down_bps))}/s"
            )
        self.root.after(1000, self._poll_stats)

    def _on_close(self) -> None:
        self.stop_server()
        self.root.destroy()

    def setup_windows_shortcut_and_firewall(self) -> None:
        if sys.platform != "win32":
            return
        try:
            target = sys.executable if getattr(sys, "frozen", False) else str(Path(__file__).resolve())
            workdir = str(Path(target).parent)
            ps_shortcut = (
                "$s = (New-Object -ComObject WScript.Shell).CreateShortcut("
                "[Environment]::GetFolderPath('Desktop') + '\\Gutur Gu Server.lnk'); "
                f"$s.TargetPath = '{target}'; $s.WorkingDirectory = '{workdir}'; $s.Save()"
            )
            subprocess.run(["powershell", "-NoProfile", "-Command", ps_shortcut], check=True)

            ps_fw = (
                "Start-Process powershell -Verb RunAs -Wait -ArgumentList "
                "'-NoProfile -Command \"New-NetFirewallRule -DisplayName ''Gutur Gu HTTP 8080'' "
                "-Direction Inbound -Protocol TCP -LocalPort 8080 -Action Allow -Profile Any -ErrorAction SilentlyContinue; "
                "New-NetFirewallRule -DisplayName ''Gutur Gu UDP 8888'' "
                "-Direction Inbound -Protocol UDP -LocalPort 8888 -Action Allow -Profile Any -ErrorAction SilentlyContinue\"'"
            )
            subprocess.run(["powershell", "-NoProfile", "-Command", ps_fw], check=False)
            messagebox.showinfo("Setup Complete", "Desktop shortcut created & Firewall ports 8080/8888 allowed!")
        except Exception as exc:
            messagebox.showerror("Setup Error", f"Could not complete Windows setup:\n{exc}")


def main():
    root = tk.Tk()
    GuturGuGuiApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
