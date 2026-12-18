# Simplify and code review of PRs 1-18

Scope: Kotlin added since the repo reset (f2977c1..1.8.28). Small cleanups and five bug fixes are in this branch
(see `changelog.d/code-review-cleanup.md`). Untested on a device; CI's `test` check is the compile check.

Larger refactors: done in the follow-up branch (`changelog.d/refactors.md`), except these two:
- The chat log archive finds a time by binary search over one-line requests, carrying seek state across taps
  (`ChatLogArchive.seekBefore`, `EarlierCursor`). If the justlog/rustlog instances take `from`/`to` on the channel
  endpoint, one request per page would do; logs.ivr.fi can't be reached from the build container to check.
- `BackgroundLurk.Lane` keeps two flags (`stop`, `restart`) where one stop reason would do.

Watched minutes: `WatchReporter.track(login, rank, stream?, playing)` registers a player; one loop (1 s, main
thread for `playing`) credits at most `CREDITED` = 2 channels, lowest rank first: main player, heard tiles, other
tiles, lurks. The "Load earlier messages" row stays a list item; `jumpToNewest()` is the only place that adds it to
the index. Untested on a device.
