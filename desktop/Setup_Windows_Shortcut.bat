@echo off
chcp 65001 >nul
cd /d "%~dp0"

echo ============================================
echo   Gutur Gu Windows Setup ^& Shortcut Creator
echo ============================================
echo.

:: 1. Setup venv & dependencies
if not exist ".venv\Scripts\python.exe" (
    echo [1/3] Creating Python .venv...
    python -m venv .venv
    if errorlevel 1 (
        echo [ERROR] Python 3 not found. Install Python 3 from python.org ^(check "Add Python to PATH"^).
        pause
        exit /b 1
    )
)
echo [1/3] Installing qrcode + imageio-ffmpeg + pillow...
.venv\Scripts\python.exe -m pip install --upgrade pip >nul
.venv\Scripts\pip.exe install -r requirements.txt

:: 2. Allow ports 8080 (TCP) and 8888 (UDP) in Windows Firewall (requests Admin once)
echo [2/3] Adding Windows Firewall rules for ports 8080 (TCP) and 8888 (UDP)...
powershell -NoProfile -Command "Start-Process powershell -Verb RunAs -Wait -ArgumentList '-NoProfile -Command \"New-NetFirewallRule -DisplayName ''Gutur Gu HTTP 8080'' -Direction Inbound -Protocol TCP -LocalPort 8080 -Action Allow -Profile Any -ErrorAction SilentlyContinue; New-NetFirewallRule -DisplayName ''Gutur Gu UDP 8888'' -Direction Inbound -Protocol UDP -LocalPort 8888 -Action Allow -Profile Any -ErrorAction SilentlyContinue\"'"

:: 3. Create Desktop Shortcut (minimized launcher so only the GUI window shows)
echo [3/3] Creating "Gutur Gu Server" shortcut on Desktop...
powershell -NoProfile -Command "$s = (New-Object -ComObject WScript.Shell).CreateShortcut([Environment]::GetFolderPath('Desktop') + '\Gutur Gu Server.lnk'); $s.TargetPath = '%~dp0start_server_windows.bat'; $s.WorkingDirectory = '%~dp0'; $s.WindowStyle = 7; $s.IconLocation = 'shell32.dll,14'; $s.Save()"

echo.
echo [DONE] Desktop par "Gutur Gu Server" shortcut ban gaya hai!
echo Ab aap uspar double-click karke GUI server chala sakte hain.
pause
