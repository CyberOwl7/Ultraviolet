#!/usr/bin/env bash
# Sends the newest built APK to the phone over Wi-Fi (open the link it prints on the phone). Without a built APK,
# or when the source changed since it was built, it offers to build one first.
# Calls scripts/run.ps1 send-apk, which needs PowerShell 7 (pwsh).
set -euo pipefail
command -v pwsh >/dev/null || { echo "PowerShell 7 (pwsh) is needed: https://aka.ms/install-powershell" >&2; exit 1; }
exec pwsh -NoProfile -File "$(dirname "$0")/run.ps1" send-apk "$@"
