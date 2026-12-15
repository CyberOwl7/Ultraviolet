@echo off
setlocal
rem Double-click to build Ultraviolet: asks Release or Debug (Enter = Release), builds the APK into apk\, then installs
rem it on a phone connected over USB or offers to send it over Wi-Fi. "Build Ultraviolet.cmd debug" (or release) skips the question.
cd /d "%~dp0.."
rem The runner first gets the latest commit from GitHub, which can rewrite this file while it runs.
rem cmd.exe reads batch files as it goes, so the rest is one block, read whole before it runs. echo, if and
rem pause keep ERRORLEVEL, so exit /b returns the runner's exit code.
(
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0run.ps1" build %*
  if errorlevel 1 (echo. & echo Build failed, see the messages above.)
  echo.
  if not defined CI pause
  exit /b
)
