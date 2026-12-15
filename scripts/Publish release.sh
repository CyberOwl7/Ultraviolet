#!/usr/bin/env bash
# Publishes a release built here: suggests the next version (Enter takes it; or pass one), checks everything, asks
# to go ahead, builds the signed APK and uploads it to a GitHub Release with gh. "<version> -ActionsBuild" only
# tags and pushes, and GitHub Actions builds and publishes. Run it again after a failed push or upload.
# Calls scripts/run.ps1 publish, which needs PowerShell 7 (pwsh).
set -euo pipefail
command -v pwsh >/dev/null || { echo "PowerShell 7 (pwsh) is needed: https://aka.ms/install-powershell" >&2; exit 1; }
exec pwsh -NoProfile -File "$(dirname "$0")/run.ps1" publish "$@"
