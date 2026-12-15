@echo off
setlocal
rem Double-click to run the unit tests (Gradle) and the build-ID script's tests (Node.js, if installed).
cd /d "%~dp0.."
rem cmd.exe reads batch files as it goes, so the rest is one block, read whole before it runs. echo, if and
rem pause keep ERRORLEVEL, so exit /b returns the runner's exit code.
(
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0run.ps1" test %*
  if errorlevel 1 (echo. & echo Testing failed, see the messages above.)
  echo.
  if not defined CI pause
  exit /b
)
