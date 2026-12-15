@echo off
setlocal
rem Double-click to send the newest built APK to the phone over Wi-Fi (open the link it prints on the phone).
rem Without a built APK, or when the source changed since it was built, it offers to build one first.
cd /d "%~dp0.."
rem cmd.exe reads batch files as it goes, so the rest is one block, read whole before it runs. echo, if and
rem pause keep ERRORLEVEL, so exit /b returns the runner's exit code.
(
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0run.ps1" send-apk %*
  if errorlevel 1 (echo. & echo Sending failed, see the messages above.)
  echo.
  if not defined CI pause
  exit /b
)
