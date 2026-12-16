# Code and gap check: thread-safety fixes in Drops and Whispers, stale open items, gaps left

A read-through of the code added since the repository restart (PRs #2-#12: drops, whisper history, chat log
service, notification rules, updater, onboarding) plus pattern checks over the whole app (response bodies closed,
shared collections on `@AppScope`, exported components, `!!`/`first()` on possibly empty lists, token refresh).
Most of it held up; what was fixed and what is left is below.

## Fixed on this branch
- `Drops`: `tried` was a plain `HashSet` used from several coroutines of the app scope (`Dispatchers.Default`, so
  several threads): now a concurrent set. Claim all, auto-claim and the bar could claim the same drop twice (check,
  then add, on `_claiming`): the check and the add are now one `update`. `refresh()` is synchronized and the fields
  the coroutines share are `@Volatile`.
- `Whispers`: `conversationsRead` (added on the main thread, removed from the app scope when a read fails) is a
  concurrent set; `historyAtMs` is `@Volatile`.

## HANDOFF.md "Open items" that are out of date (checked in the code, 2026-12-16)
- Multi-view tiles have `PlaybackResilience`, `AdBlocker`, latency and `ProgramTimeDrift`; the mini player and
  multi-view hear raids / stream-down / `commercial`, and the mini player has its ad-break note.
- Logout stops background lurks (`AccountCleanup` → `BackgroundLurk.stopAll`); lurks start their own
  `LurkService` and catch a refused foreground start.
- Chat keeps running in the background (`BackgroundChat`, Settings › Chat); Settings › Chat history can clear the
  phone's log.
- Moderation: shield mode chip, blocked terms and banned list (`ModLists`), `/raid` `/vip` `/unvip` `/mod` `/unmod`
  commands, `/me`; Settings shows an expired web login. `swipeDownToMinimize` and FollowingPage's `tag` are gone.

## Gaps left (most useful first)
- **Multi-view reports no watched minutes** (`WatchReporter` follows `NowPlaying` and background lurks only), so
  drops, watch streaks and points don't move for tiles, although `Drops` follows the drops topic while tiles play.
  Twitch credits 2 channels at once, so at most 2 tiles would need reports.
- **Multi-view tiles** still lack banners, chat history, the user card, clip cards and presence.
- **Drops:** no "farm" mode (auto-lurk choosing a channel from a campaign's allowed channels).
- **OBS remote:** no studio mode, transitions, scene items, replay buffer or volume.
- **Twitch's integrity check** still blocks follow/unfollow, points claims and (probably) redeems through GQL; the
  fallback is Twitch's own page.
- **Untested on a device:** drops, whisper history, chat log service (logs.ivr.fi), web login in the WebView,
  Samsung device-code login: see the topic notes.

## Smaller risks noticed, not changed
- core reads response bodies on the caller's dispatcher (`Call.await()` then `body.string()`), so calls made from a
  view model's scope read on the main thread. Fine for small answers (TLS reads aren't caught by StrictMode), but
  a big one (a 7TV set is up to 2.4 MB) on Main would cost frames. Only `PlaybackResolver` switches to IO.
- `MainActivity.onCreate` reads appearance settings with `runBlocking` (no theme flash; a slow disk delays start).
- `ChatHistory.fromArchive`: if a log service ignores `limit` and sends a whole day, the lines of that day older
  than the 200 shown are skipped (the cursor moves to the day before).
- `runCatching` around suspend calls (≈ 300 places) also catches `CancellationException`; harmless where the
  coroutine ends right after, but a loop that keeps going after a caught cancel would not stop.
