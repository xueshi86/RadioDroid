@echo off
setlocal
REM ============================================================
REM  RadioDroid one-shot ADB installer
REM
REM  Usage:   install-adb.bat <path-to-apk>
REM  Example: install-adb.bat RadioDroid-Free-v1.16-release.apk
REM
REM  adb installs are NOT subject to the Android 2027
REM  developer-verification 24-hour waiting flow, so this is the
REM  fastest way to install/update the app on GMS-certified
REM  devices after enforcement begins.
REM
REM  Requires Android platform-tools (adb) in PATH.
REM ============================================================

if "%~1"=="" (
    echo Usage: %~nx0 ^<path-to-apk^>
    echo Example: %~nx0 RadioDroid-Free-v1.16-release.apk
    exit /b 1
)

where adb >nul 2>nul
if errorlevel 1 (
    echo [ERROR] adb not found in PATH.
    echo         Install Android platform-tools first:
    echo         https://developer.android.com/tools/releases/platform-tools
    exit /b 1
)

adb get-state >nul 2>nul
if errorlevel 1 (
    echo [ERROR] No device connected. Enable USB debugging on the phone,
    echo         connect it and authorize this computer, then retry.
    exit /b 1
)

echo Installing "%~1" ...
adb install -r "%~1"
endlocal
