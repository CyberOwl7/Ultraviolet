@echo off
setlocal
rem Double-click to run the unit tests (Gradle) and the build-ID script's tests (Node.js, if installed).
cd /d "%~dp0.."
rem cmd.exe reads batch files as it goes, so the rest is one block, read whole before it runs. pause
rem makes a bare exit /b return 0, so the runner's exit code is kept in CODE.
(
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0run.ps1" test %*
  call set "CODE=%%errorlevel%%"
  setlocal EnableDelayedExpansion
  if !CODE! neq 0 (echo. & echo Testing failed, see the messages above.)
  echo.
  if not defined CI pause
  exit /b !CODE!
)
