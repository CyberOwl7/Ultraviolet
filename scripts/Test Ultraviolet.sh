#!/usr/bin/env bash
# Runs the unit tests (Gradle) and the build-ID script's tests (Node.js, if installed).
# Calls scripts/run.ps1 test, which needs PowerShell 7 (pwsh).
set -euo pipefail
command -v pwsh >/dev/null || { echo "PowerShell 7 (pwsh) is needed: https://aka.ms/install-powershell" >&2; exit 1; }
exec pwsh -NoProfile -File "$(dirname "$0")/run.ps1" test "$@"
