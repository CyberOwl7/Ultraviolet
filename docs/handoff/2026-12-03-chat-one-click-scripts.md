# Windows scripts: four double-click files (Build, Rebuild (all), Send APK to phone, Publish release), as in Nagare

- Decision: `Publish release.cmd` = `publish-release.ps1` (gh install/login offers) -> `release.js --local --ask`.
  Without `--ask` release.js asks nothing, so the documented `node scripts/release.js <version>` (CI builds) is unchanged.
- Decision: the release commit and tag are made before the tests/build (as before), so the APK's build ID is the
  release commit; a failure undoes them, nothing is pushed. Re-running resumes an unfinished `[local-build]` release.
- Decision: the suggested version is a semver patch bump (`version.next(newest, "patch")`) of the higher of
  `version.properties` and the newest tag, as the shared spec asks. From a beta (1.7.0-beta.12) that is the release
  (1.7.0), not the next beta; typing `beta` or the exact version still works. Change that one line if betas should
  be the default.
- `ask()` in release.js reads answers through a child `powershell` on Windows (never node's own stdin), so the build
  started afterwards can still read the console (release-key password prompt).
- Verified here: release.js flows against a local bare remote with fake `gh` and `build.sh` (new release, failed
  upload -> resume, failed push -> resume, failed build -> undo, existing tag refused, closed stdin, documented release path).
- Not verified: every `.ps1`/`.cmd` (no PowerShell here), the winget installs, `gh auth login`, the key creation
  prompt, the Wi-Fi offer after a build, the PowerShell answer reader. An old `Build Ultraviolet (release).cmd`
  started once after the merge runs the new build.ps1 (it still takes `-Release`).
