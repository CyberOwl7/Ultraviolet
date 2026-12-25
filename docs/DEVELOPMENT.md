# Ultraviolet: building, releasing and contributing

## Setting up a Twitch Client ID (once)

1. Go to [dev.twitch.tv/console/apps](https://dev.twitch.tv/console/apps) › **Register Your Application**.
2. Name: anything. OAuth Redirect URL: `http://localhost` (not used, but required). Category: *Application
   Integration*. **Client Type: Public.**
3. Copy the **Client ID** into `gradle.properties` (`twitch.clientId=...`, committed): every build uses it, on any
   PC and on GitHub, with nothing to set up. It isn't a secret (a Public client's ID ships in every APK).
4. To use another ID for one PC or build, set the `TWITCH_CLIENT_ID` environment variable or put
   `twitch.clientId=...` in `local.properties` (not committed); either wins over the committed one, the environment
   first. For GitHub builds, an Actions variable or secret `TWITCH_CLIENT_ID` does the same.

## Scripts

One runner, `scripts/run.ps1` (Windows PowerShell 5.1 or PowerShell 7; Linux/macOS need
[PowerShell 7, `pwsh`](https://aka.ms/install-powershell)), and one entry point per task in `scripts/`: a `.cmd` to
double-click on Windows and a `.sh` with the same name for Linux/macOS.

| Entry point (`.cmd` / `.sh`) | Runner command | Does |
|---|---|---|
| `Build Ultraviolet` | `build [release\|debug] [-NoInstall] [-Refresh]` | Asks `Release or Debug? [R/d]` (Enter = release; an argument skips the question), builds the APK into `apk/`, installs it over USB if a phone is connected, else offers to send it over Wi-Fi. The first release build offers to create the release key. |
| `Rebuild Ultraviolet (all)` | `rebuild` | For when builds act up: stops Gradle, deletes all build outputs and caches, builds debug (re-checking every dependency download), runs the tests, builds release (skipped with exit code 2 if there is no release key). Installs nothing. |
| `Test Ultraviolet` | `test [-Refresh]` | Unit tests (`./gradlew test`) and `node --test scripts/build-id.test.cjs`. |
| `Publish release` | `publish [version]`, `publish <version> -ActionsBuild` | See *Releases*. |
| `Send APK to phone` | `send-apk` | Serves the newest APK over Wi-Fi (open the printed link on the phone); builds first if there is none or the source changed since. |
| — | `make-key [-IfMissing]` | Creates the release signing key (an existing one is only replaced after asking, and kept as a backup). |
| — | `setup` | Only the JDK and Android SDK checks/installs. |
| Cloud build of any branch | — | Actions › *Build APK* › Run workflow |

Prerequisites: on Windows nothing (the runner installs Temurin JDK 21 with winget, the Android command-line tools and
SDK packages); on Linux/macOS `pwsh`, a JDK 17+ and an Android SDK (`ANDROID_HOME` or the default location; the SDK
packages are installed). `Send APK to phone`, `Publish release` and the build ID need [Node.js](https://nodejs.org)
(LTS); publishing needs `git` and the GitHub CLI (`gh`, offered via winget on Windows).
Secrets (names only; none are stored in the repository): the release key `~/.android/ultraviolet-release.jks` with
its password in `ultraviolet-release.password.txt` next to it, or `UV_KEYSTORE_PASSWORD` (`UV_KEY_ALIAS` overrides
the alias); for GitHub Actions the repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
`KEY_PASSWORD`. Optional: `TWITCH_CLIENT_ID` (overrides the committed Client ID). `CI=1` makes the runner ask nothing.

`build` and `rebuild` first get GitHub's latest `main` (skipped without git or on a detached HEAD). On another
branch they switch to `main` when that loses nothing (nothing uncommitted, every commit on GitHub), and warn if the
branch isn't merged yet; otherwise they build that branch, fast-forwarded to GitHub's copy; `Publish release` likewise
leaves a merged branch for `main`. If the fetch or fast-forward fails (offline, local commits, uncommitted changes),
they warn and build your local copy. Built APKs land in `apk/`. Debug builds have their own app ID
(`app.ultraviolet.debug`), so they install next to a release build.

Plain Gradle works too: `./gradlew test`, `./gradlew :app:assembleDebug`, `./gradlew :app:installDebug`.

## Releases

1. Once: the signing key. The first release build (or `Publish release`) offers to create it in
   `~/.android/ultraviolet-release.jks` (`%USERPROFILE%\.android` on Windows), with a random password saved next to
   it; `scripts/run.ps1 make-key` does it on its own. If you already have the key, copy it there instead. For builds by GitHub Actions,
   add the four secrets it names (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) in the
   repository's Actions settings. **Back up the `.jks` file and its password**: without them, installed apps can't be
   updated.
2. Each release: double-click `Publish release.cmd` (or run `scripts/Publish release.sh`). It checks the GitHub CLI
   first (offers `winget install GitHub.cli` on Windows, and `gh auth login`), brings `main` up to date (a merged branch is left for `main`), suggests the next
   version (a patch bump of the higher of `version.properties` and the newest tag; Enter takes it, or type a version
   or `beta` / `rc` / `release` / `minor` / `major`; an existing tag is refused), sets up the JDK/SDK and the release
   key, shows what it will do and asks to go ahead. Then it sets the version, folds `changelog.d/` into
   `CHANGELOG.md`, commits and tags `vX.Y.Z`, runs the tests and builds the APK signed with your release key; only if
   they pass does it push and publish the GitHub Release with the APK. If they fail, the release commit and tag are
   undone and nothing is pushed. If the push or upload fails, run it again: it finishes that release instead of
   making a new one. The tag carries `[local-build]`, so the *Release* workflow skips it.
   `-beta.N` / `-rc.N` versions become pre-releases.
   `Publish release <version|beta|rc|release|patch|minor|major> -ActionsBuild` (or `node scripts/release.js
   <version>`) only tags and pushes, and the *Release* workflow builds the signed APK and publishes it.
3. In Obtainium: *Add app* › `https://github.com/CyberOwl7/Ultraviolet` (turn on *Include prereleases* to get betas).
   The repository is private, so Obtainium needs a GitHub token with read access to it (*Settings › GitHub*).
4. Or let the app update itself: *Settings › Updates* looks for a newer release when the app opens and once a day,
   and installs it after a tap (`update/AppUpdates.kt`: SHA-256 checked against GitHub's asset digest, then Android's
   `PackageInstaller`). No token needed for the public repository (an optional one raises GitHub's rate limit). Only
   release builds signed with the release key update this way: Android refuses an APK signed with another key, so
   keep that key safe (losing it means every user has to reinstall).

Versions: `MAJOR.MINOR.PATCH`, with `-beta.N` and `-rc.N` test builds, kept in `version.properties` only
(`node scripts/version.js` shows or sets it). The Android versionCode is derived from it and always grows.
Every build also embeds a build ID (`scripts/build-id.cjs`: git short sha, plus `-dirty.<hash>` for uncommitted
changes; needs `node`, else `nogit`; `ULTRAVIOLET_BUILD_ID` overrides it), shown as `0.2.0-beta.14 (build 3fa9c1e)`
in the debug report and the build output. Test it with `node --test scripts/build-id.test.cjs`.

## Project layout

- `core/twitch` – plain Kotlin, no Android: Twitch login (device code), Helix API, the shared EventSub WebSocket,
  chat parsing, playback resolver. Unit-tested against a local mock server (`./gradlew :core:twitch:test`).
- `app` – the Android app: Jetpack Compose UI, Hilt, Media3 playback service, session store, WorkManager check.

## Texts and languages

- Every text the user sees is a string resource (`app/src/main/res/values/strings_*.xml`, in English); anything counted is a
  `<plurals>`. Whole sentences with placeholders, not pieces put together in code: other languages order and bend words
  differently. Code without a `Context` uses `language/AppTexts.kt`. The log and the debug report stay in English.
- `core/twitch` has no resources: its sentences are listed in `text/CoreText.kt`, each with a resource of the same name in
  `strings_core.xml` (`CoreTextResources.kt` ties them together, so a new one doesn't compile without it).
- A language is one `values-<code>/strings.xml` with every text, in the order of the English files, and a line in
  `res/xml/locales_config.xml`: that puts it in *Settings › Appearance › Language* and in Android's own per-app language
  setting (`language/AppLanguage.kt`). Its `language_tag` is the language's own code, which picks its plural and number rules.
- Settings that a text names ("Settings › Watch streaks") have to be called what the page is called in that language.
- Translations are often a third longer than English: a row of buttons is a `FlowRow`, a bar's title a `BarTitle`.
- A text without a translation is shown in English, so a new feature doesn't have to wait for its translations.
  `TranslationsTest` checks names and placeholders in every language.

## Working on this repository

- Changes for users go in `changelog.d/<branch>.md`, not `CHANGELOG.md` (see `changelog.d/README.md`).
- Session notes go in `docs/handoff/` (see `docs/handoff/README.md`); the overview is `docs/HANDOFF.md`.
- Merge `main` into your branch right before opening a pull request.
