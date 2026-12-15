# Scripts: one runner (scripts/run.ps1) plus five entry points (.cmd + .sh): Build, Rebuild (all), Test, Publish release, Send APK to phone

- `run.ps1` folds in build.ps1 (Windows JDK/SDK installs, pull-latest, build ID, USB install / Wi-Fi offer),
  build.sh (Linux/macOS JDK check and SDK package install), rebuild.*, send-apk.*, publish-release.* and
  make-release-key.* (`make-key`: creates if missing; run alone it offers to replace an existing key, keeping a
  backup, as make-release-key.sh did). Written for Windows PowerShell 5.1 and pwsh 7, so the .cmd files still use
  `powershell`; the .sh files need `pwsh` (new prerequisite on Linux/macOS).
- release.js `--local` now calls `run.ps1` (pwsh, or powershell on Windows without pwsh) for setup, key, test and
  release build on every platform; before, Linux/macOS skipped setup and the key prompt.
- Behaviour changes: rebuild runs the tests between debug and release; send-apk treats an APK older than any file in
  app/, core/, gradle/ or the root *.kts/*.properties as stale and offers a build; Linux/macOS builds now offer the
  Wi-Fi send when no phone is on USB (as Windows did); the key creation no longer prints the password (it points at
  the password file).
- Not verified: nothing in run.ps1 or the .cmd files was run (no PowerShell or Android SDK in the container, and
  downloading pwsh was not allowed); .sh files pass `bash -n`; release.js passes `node --check`.
