@echo off
setlocal
rem Double-click to publish a release built on this PC: suggests the next version (Enter takes it), checks everything,
rem asks to go ahead, then builds the signed APK here and uploads it to a GitHub Release with the GitHub CLI (gh).
rem Run it again after a failed push or upload: it finishes that release.
cd /d "%~dp0.."
rem The runner gets the latest main from GitHub, which can rewrite this file while it runs.
rem cmd.exe reads batch files as it goes, so the rest is one block, read whole before it runs. pause
rem makes a bare exit /b return 0, so the runner's exit code is kept in CODE.
(
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0run.ps1" publish %*
  call set "CODE=%%errorlevel%%"
  setlocal EnableDelayedExpansion
  if !CODE! neq 0 (echo. & echo Publishing failed, see the messages above.)
  echo.
  if not defined CI pause
  exit /b !CODE!
)
