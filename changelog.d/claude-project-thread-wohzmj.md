### Added
- **In-app updates** (Settings › Updates): the app looks for a newer release on GitHub when it opens and once a day,
  shows what's new, and on *Update* downloads the APK, checks its SHA-256 against GitHub's and hands it to Android's
  installer. *Later* puts the offer off for a day, *Skip this version* until a newer one is out; betas are optional.
  No account or token needed; an optional GitHub token (kept encrypted, left out of backups) raises GitHub's limit on
  checks. Obtainium keeps working as before.
