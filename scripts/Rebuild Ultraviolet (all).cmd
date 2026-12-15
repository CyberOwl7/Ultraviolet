@echo off
setlocal
rem Double-click to rebuild from scratch when builds act up: stops Gradle, deletes all build outputs and caches, then
rem builds the debug APK, runs the tests and builds the release APK (if the release key exists) into apk\. Installs nothing.
cd /d "%~dp0.."
rem The runner first gets the latest commit from GitHub, which can rewrite this file while it runs.
rem cmd.exe reads batch files as it goes, so the rest is one block, read whole before it runs. echo, if and
rem pause keep ERRORLEVEL, so exit /b returns the runner's exit code (2: the release build was skipped).
(
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0run.ps1" rebuild %*
  if errorlevel 3 (echo. & echo Rebuild failed, see the messages above.) else if errorlevel 2 (echo. & echo Debug build and tests done; the release build was skipped, see the message above.) else if errorlevel 1 (echo. & echo Rebuild failed, see the messages above.)
  echo.
  if not defined CI pause
  exit /b
)
