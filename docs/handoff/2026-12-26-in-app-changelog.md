# Changelog in the app

*Settings › Changelog* lists every version's changes from `CHANGELOG.md`. Drawn with the real file in Robolectric; not run on a phone.

- The file is packed into the app at build time (`packageChangelog` in `app/build.gradle.kts`), not read from GitHub: it works offline,
  without GitHub's request limit, and in debug builds. It adds about 60 KB to the APK.
- `changelog.d/` fragments go under [Unreleased], so a build between releases starts with "Since <version>".
- A version released without notes (1.9.1) has no section. The page says so when that version is installed and nothing newer is listed.
- "Developer" sections and versions with nothing else are left out. The notes themselves are in English in every language; the
  page's own texts aren't translated yet.
- The update prompt still shows the notes of the version it offers, from GitHub Releases (`ReleaseNotes.plain`).
- `ChangelogTest` reads the real file: a heading without a date or Markdown the page can't show fails it.
