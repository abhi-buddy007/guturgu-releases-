@echo off
cd /d "%~dp0"

:: Create venv + install dependencies on first run
if not exist ".venv\Scripts\pythonw.exe" (
    echo Creating Python virtual environment...
    python -m venv .venv
    if errorlevel 1 (
        echo [ERROR] Python 3 not found. Please install Python 3 from python.org and check "Add Python to PATH".
        pause
        exit /b 1
    )
    .venv\Scripts\python.exe -m pip install --upgrade pip
    .venv\Scripts\pip.exe install -r requirements.txt
)

:: Stop any previous guturgu_server / guturgu_gui instance so ports 8080/8888 are free
powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"CommandLine LIKE '%%guturgu_%%'\" | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }" >nul 2>&1

:: Launch clean GUI without keeping a black CMD window open
start "" ".venv\Scripts\pythonw.exe" "guturgu_gui.py"
