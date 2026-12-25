# The audit checklist's open decisions, all applied

All 46 suggested changes from the December audit (`2026-12-21-audit-*.md`) are in the code now. Nothing ran on a phone.

## Were already done by other work
Marking a stream as reminded only once its lurk counted; lurks recovering from errors; multi-view tiles counted against lurks; moderator
commands in multi-view; the channel lookup's retry; asking Twitch about a token before refreshing it; file access off in every web view;
whispers cleared at logout; a failed auto-claim tried again; a lockdown refused until the chat modes are known.

## Choices made
- **Quiet hours:** "No notifications" is about sound, so lurks run; "No checks" is about battery, so they wait.
- **Stop on the lurk notification** rests a stream still to keep for an hour (`BackgroundLurk.restingStreams`, in memory). Anything else
  isn't lurked again, as before.
- **Missed streams, told early:** `missed_told_` (told, the save still tried) is apart from `missed_` (done with).
- **Order in `StreakWorker`:** streaks at risk, then missed streams, then lurks by turns. The turns would take the lane the saves need.
- **Data saver and downloads:** any metered action holds them, also "Limit", as a download has one fixed quality.
- **Log in again** refuses another account rather than rebuilding every screen.
- **`AppNav`:** the NavHost's view models live in `PlayerHostViewModel.screens`: they outlive a rotation, and are cleared when the
  login or guest session ends (the `onDispose` in `MainNav`).
- **Previews** are kept in memory only, so the first look at a list after a start loads them again.

## Downloads (`downloads/`)
- Media3's `PlatformScheduler` job starts the foreground service from the background, which Android 12+ refuses with an exception nothing
  catches. `DownloadResumeWorker` replaces it: it runs the shared `DownloadManager` inside a WorkManager job (10 minutes at a time) and
  pauses it when the time is up. The service resumes it in `onCreate`.
- Android 15's six hours: `onTimeout` hands over to the same job.

## Not certain
- The shape of `points-spent` is from open source code, not from a real message.
- `lastBroadcast` in `users(ids:)` was asked live, signed out, and answered. While a stream runs it is that stream.
- What Twitch does with the app keeping the User-Agent of the integrity token and the watched-minutes report.

## Checked
- New unit tests: `ReconnectorTest`, `LastStreamsTest`, `ScheduleRemindersTest`, and cases in the tests of EventSub, live events, OBS, data
  saver, backups, streaks, chat history and the debug log.
- The real app on a simulated Android 14: start, guest, channel link, rotation, leaving and coming back.
- Lint: the one older error (`MultiViewService.kt`, MissingPermission).

## To check on a phone
- [ ] Start a download, turn Wi-Fi off, close the app, turn Wi-Fi on: it goes on within some minutes. With the data saver on, it doesn't on
  mobile data.
- [ ] A download longer than 6 hours on Android 15 or newer.
- [ ] Quiet hours "No notifications": a listed channel that goes live is lurked. "No checks": it isn't.
- [ ] Without the notification permission, a lurk runs and shows under Android's active apps.
- [ ] Spend points on twitch.tv with the channel open in the app: the balance follows within seconds.
- [ ] Follow someone and claim a bonus: still works (User-Agent and TV login changed).
- [ ] Log out and in: home, chat and the widget show only the new login. Backup & restore offers the copy.
- [ ] "Log in again" with another account: refused with a note.
- [ ] A past video on mobile data with the data saver set to stop: "Play anyway" plays it. A saved one plays at once.
- [ ] Airplane mode with a stream playing in the background: stopped after 10 minutes, "Try again" starts it.
- [ ] Bell on a planned stream with notifications off: Android asks.
- [ ] OBS remote: leave the app for 6 minutes and come back: connected again.
