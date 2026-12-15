# Build scripts review: no functional defects found; README drift fixed, one redundant env knob removed

- Reviewed `scripts/run.ps1` (by reading), the `.cmd`/`.sh` entry points, `build-id.cjs`, `version.js`, `release.js`,
  `changelog.js`, `serve-apk.js`, the version/build-ID wiring in `app/build.gradle.kts` and both workflows. Wrappers
  match run.ps1's commands and exit codes (rebuild's 2 included); run.ps1 is ASCII and uses only PS 5.1-safe syntax.
- Changed: README's paragraph on what `build`/`rebuild` pull (it described an older behaviour), `-Refresh` documented;
  `UV_NO_INSTALL` removed (only release.js set it, next to `-NoInstall`).
- Verified here: `node --test scripts/build-id.test.cjs` (5/5), `node --check` on every script, `bash -n` on the .sh
  files, `version.js`/`changelog.js` read-only modes; `GRADLE_OPTS=-Dorg.gradle.caching=false` (rebuild) does override
  `org.gradle.caching=true` in gradle.properties (checked with a scratch Gradle project).
- Not verified: run.ps1 and the .cmd files were not executed (no PowerShell); `./gradlew` stops at the Android Gradle
  plugin (no network for plugins, no Android SDK).
- Was open (all fixed in the follow-up below): `docs/HANDOFF.md` > Building and testing still names the removed `scripts/build.sh`/`build.ps1`; the comment in
  `app/build.gradle.kts` (signingConfigs) points at a missing `scripts/README.md` (left alone: app/ edits need a
  version bump); Settings shows neither version nor build ID (only the debug report does).

## Follow-up PR
Follow-up to #131: version + build ID on the Settings main page, a PR parse check for `scripts/run.ps1`, stale doc pointers fixed.

- Settings: last item on the root page (`SettingsScreen.kt`, key `"version"`, string `settings_version` in
  `strings_player.xml`) shows `Ultraviolet <VERSION_NAME> (build <BUILD_ID>)`, same source as `DebugReport.kt`.
  Not verified: no Android SDK here, so it was neither compiled nor seen on a device.
- `.github/workflows/scripts-check.yml` (new; there was no PR workflow): on PRs touching `scripts/`, parses
  `scripts/run.ps1` with the PowerShell parser and runs `node --test scripts/build-id.test.cjs`. Not run here (no `pwsh`).
- Release notes are still extracted twice (`release.js` `publish()` for local builds, an `awk` step in
  `release.yml` for `-ActionsBuild`). Left alone on purpose: they run in different places, the logic is equivalent
  (section from `## [<v>]` to the next `## `, fallback "Ultraviolet <v>"), and sharing it would mean a new
  `release.js` mode that can only be tested by a real tagged release in Actions. Keep them in sync if one changes.
