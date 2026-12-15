#!/usr/bin/env bash
# Builds Ultraviolet: asks Release or Debug (Enter = Release; "debug" or "release" skips the question), builds the
# APK into apk/, then installs it on a phone connected over USB or offers to send it over Wi-Fi.
# Calls scripts/run.ps1 build, which needs PowerShell 7 (pwsh).
set -euo pipefail
command -v pwsh >/dev/null || { echo "PowerShell 7 (pwsh) is needed: https://aka.ms/install-powershell" >&2; exit 1; }
exec pwsh -NoProfile -File "$(dirname "$0")/run.ps1" build "$@"
