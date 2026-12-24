@echo off
REM ============================================================
REM SafeHer Backend Startup Script
REM ------------------------------------------------------------
REM Starts the FastAPI backend on 0.0.0.0:8080
REM - 0.0.0.0 means it listens on ALL network interfaces,
REM   so BOTH the emulator (10.0.2.2) and real phone (192.168.1.8)
REM   can reach it on the same WiFi network.
REM
REM PORT: 8080  (matches Android app's BackendConfig.kt)
REM WiFi IP: 192.168.1.8 (your laptop's current local IP)
REM ============================================================

cd /d "%~dp0lighting_backend"

echo.
echo ===================================================
echo   SafeHer Backend Starting
echo ===================================================
echo   Port    : 8080
echo   Host    : 0.0.0.0 (accessible from real device)
echo   WiFi IP : 192.168.1.8
echo.
echo   On real phone, make sure:
echo   1. Phone and laptop are on the SAME WiFi network
echo   2. Windows Firewall allows port 8080
echo      (Run: netsh advfirewall firewall add rule name="SafeHer Backend" dir=in action=allow protocol=TCP localport=8080)
echo ===================================================
echo.

python -m uvicorn app.main:app --host 0.0.0.0 --port 8080 --reload

pause
