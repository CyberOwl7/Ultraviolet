# 2026-12-10 claude/project-thread-bdi7wg

Watch streaks that were never caught or never saved; auto-lurk on two lanes with its own players; home menu entry.

## Why streams were missed / never saved (found in the code)
- **Unseen streams:** `StreakWorker` only learns a stream from `sawLive` during a check. Android defers WorkManager in
  Doze (hours), so a short stream could start and end between checks: no `session_`, so `missed()` returned at once.
  Now `unseen()` reads the newest archive VOD per offline channel (`Archives`, one Helix call shared with
  `missedTarget`) and adopts it as the latest session (`StreakSession.fromVod`, `WatchStreaks.adoptUnseen`). A channel
  never seen live is only adopted with the twitch.tv login (Twitch's after-stream answer decides).
- **Save given up after one busy try:** `saver.tryStart` failing for a transient reason (the one background slot busy
  with a lurk, app on screen, low battery) fell through to the notification, and `setMissedTold` marked it handled
  for good. Now it returns and retries every check until `TELL_BEFORE_DEADLINE_MS` (3 h) before the deadline.
- **No check after a save:** Saving stayed Saving. `confirmSave()` re-reads Twitch ≥ 20 min after the save played
  (`saved_at_`); still Suspended → `retrySave` (clears saved/saving/missed/save_failed, counts `save_tries_`), up to
  `MAX_SAVE_TRIES` = 3 plays. A save that didn't play through (`save_failed_`) is also retried within those tries.
- **App in use blocked every lurk:** the lurk used `PlaybackService` (the UI's player), so it never started while the
  app was on screen or playing.

## Auto-lurk now
- `BackgroundLurk` plays each lurk in its own ExoPlayer (OkHttp, lowest bitrate, volume 0, WAKE_MODE_NETWORK), like
  `StreakSaveService`; `LurkService` is only the foreground holder (mediaPlayback) with one notification for all
  lanes. No AdBlocker / NowPlaying / MediaSession involvement. Opening a lurked channel in the app ends that lurk
  (TakenOver). Watched = 10 min of *playing* time; Streak lurks end after `STREAK_LURK_MS` played (wall cap 2×).
  Each played minute → `WatchReporter.reportLurkMinute` (when "Report minutes watched" is on and the web login set).
  Playback failures (or a streak lurk that timed out without counting) pause that stream 30 min (`failedStreams`).
- Lanes: `LurkPlan.MAX_CONCURRENT` = 2 (Twitch credits 2 channels at once — Twitch-Channel-Points-Miner-v2 README),
  minus 1 while `NowPlaying.channel` is set; the streak save takes a lane too (`BackgroundPlayer`/`Lanes`).
  `LurkPlan.slotFor`: free lane, else replace a Balance lurk for a Streak pick.
- Home menu (`ui/home/AutoLurkMenu.kt`): Start = setting on + `StreakWorker.runSoon` (explanation dialog + exemption
  request when not exempt); Stop (while lurking) = `stopAll(remember = false)` + setting off. Starts while the app is
  on screen don't need the exemption (`BackgroundPlayer.blocked`).

## Untested / unknown
- Not compiled here (no Android SDK in the container: dl.google.com blocked). Pure parts checked with kotlinc + JUnit
  (`LurkPlanTest`, `UnseenStreamTest`). Run `./gradlew test :app:assembleDebug :app:lintDebug` first.
- On a device: two ExoPlayers in the background, usher playlists without PlaybackService's filtering data source,
  whether lurks count for Twitch without the main player's pipeline, `LurkService` stop right after start.
- Quiet hours still hold back lurks started from the menu.
