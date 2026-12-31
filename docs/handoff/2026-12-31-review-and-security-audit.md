# Code review and security audit

Review of what merged after 1.9.52's review (PRs 127, 129 and 130), read in full, and a security audit of the whole app.

- **Fixed: a channel's name in the debug log.** Multi-view's "Lining up" line (`MultiViewModel`) named the channel; the log and the report made
  from it never do. Channel, video and clip IDs stay in, as decided in the playback audit.
- **Review:** no bug found.
- **Audit:** nothing else to fix.

Read for the audit: the logins (app, twitch.tv, TV, parked accounts) and the key they are encrypted with, logging out and switching, every web
view, links and intents from outside, backups and restoring, updates, extensions, translation, the proxies, OBS, chat logs, the event list from
GitHub, saved clips, the debug log, the workflows and scripts.

## Looked wrong, but fine
- `LanguageFiles` checks Mozilla's files by MD5, and only after unpacking them. The hash is in the app, so it takes a second file for a given MD5,
  which nobody can make; a file that doesn't match is deleted before anything reads it.
- Extensions on a phone whose WebView has no profiles share the cookie store with the app's Twitch pages. Their pages are on `ext-twitch.tv`,
  another site, so a twitch.tv cookie doesn't go to them.
- The mutable `PendingIntent` in `AppUpdates` is for the app's own receiver; Android's installer has to fill it in.
- Script lists (Settings › Scripts) run in signed-in Twitch pages. The user adds them by hand; no backup file from outside brings any in, and they
  stay out of the login and payment pages.
- **Guava 33.3.1** comes with Media3 and has an advisory (CVE-2026-102554: a crafted Java-serialized object can use up the memory). The app reads no
  Java-serialized data from the network or from files. It goes with a Media3 update; forcing a newer Guava under Media3 isn't worth the risk. The other
  228 libraries in the release build, those brought along by others included, have no known advisory (osv.dev, Dec 31 2026).

## To check on a phone
Nothing: only the text of a log line changed.
