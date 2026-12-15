#!/usr/bin/env bash
# Rebuilds from scratch: deletes all build outputs and caches, builds the debug APK (re-checking every dependency
# download), runs the tests, then builds the release APK if the release key exists (else exits 2). Installs nothing.
# Calls scripts/run.ps1 rebuild, which needs PowerShell 7 (pwsh).
set -euo pipefail
command -v pwsh >/dev/null || { echo "PowerShell 7 (pwsh) is needed: https://aka.ms/install-powershell" >&2; exit 1; }
exec pwsh -NoProfile -File "$(dirname "$0")/run.ps1" rebuild "$@"
