# Audit of background services

Two passes over services, workers, notifications, the updater, the widget, presence and app start-up. Nothing here
was built or run (no SDK): every edit was checked by reading.

## Fixed in the first pass
- Notification IDs: `ChatKeepAliveService` 7179 and `MultiViewService` 7180 (both had 7178, as `StreakSaveService`).
- `MultiViewService.start` / `stop`: a stop between `startForegroundService` and `onStartCommand` is kept
  (`stopWhenStarted`) and done in `onStartCommand` after `startForeground`.
- `AppUpdates.check` and `install` run in `NonCancellable` (their callers are screens' scopes); `abandonSessions`
  abandons every session of the app (`mySessions`); `downloadOrCleanUp` deletes the half file.
- `UpdateInstallReceiver`: starts the confirmation only while the process is `STARTED`
  (`ForegroundActivity` keeps the last activity after the app is left).
- `LiveWidgetWorker` waits (10 s at most) for the session to load; `LiveWidget.showFresh` lets `LiveCheckWorker`
  draw the streams it read, instead of enqueueing a second read.
- `DataUsage.run`: adds and saves only when the counter moved; `_log.update` so `clear()` isn't undone.

## Second pass (in progress)
Read so far: the manifest and `res/xml`, `UltravioletApp`, `notify/*`, `update/*`, `widget/*`, `presence/*`,
`BackgroundChat`, `MentionAlerts`, `EmoteCacheWorker`, `BackgroundDownloads`, `MultiViewService`,
`VideoDownloadService`, `DataUsage`, the notification, alert, mention and update settings sections, the build
file and the R8 rules.

### Needs a decision
- **Downloads never resume by themselves.** `VideoDownloadService.getScheduler()` returns Media3's
  `PlatformScheduler`, and the manifest declares its job service, but the job starts the download service with an
  implicit intent (`androidx.media3.exoplayer.downloadService.action.RESTART` + the package), and
  `VideoDownloadService` has no intent filter for that action in the manifest (Media3's guide: "needed for
  Scheduler"). So a download that waits for the network is not picked up when the network returns; it goes on
  when the Downloads list is next opened, then inside the app's process without the foreground service. Adding
  the filter is one manifest line, but on Android 12+ the job would then start a foreground service from the
  background, which Android refuses (`ForegroundServiceStartNotAllowedException`); whether Media3 1.11.1 catches
  that inside its job service couldn't be checked here. Either add the filter and try it on a phone, or drop the
  scheduler (and the job service's manifest entry) and resume when the app opens.
- `VideoDownloadService` is a `dataSync` foreground service: Android 15 ends those after 6 hours in 24
  (`Service.onTimeout(int, int)`, then a crash if it is still running). Whether Media3 1.11.1's `DownloadService`
  handles the timeout couldn't be checked; a very long download on a slow line could reach it.
- Schedule reminders (`ScheduleReminders`) belong to the phone, not the account: they stay after a logout and
  fire for the next account; a reminder for a stream that was cancelled or moved still fires at the old time
  (nothing looks at the schedule again).
- An account change without a logout (`AccountCleanup.beforeLogin`) keeps `known_live_ids` and the stream alerts'
  `matched`: the first check for the new account announces every followed channel that is live (5 at most, plus
  the summary) as "went live".

### Left as is
- `LiveCheckWorker` with quiet hours' "No checks": a channel that was live before, ended and started again
  during the quiet hours is not announced afterwards (it is still in `known_live_ids`).
- `LiveCheckWorker` saves `known_live_ids` before it posts: a run killed in between loses those notifications.
- `UpdateWorker` marks a version as notified also when notifications are not allowed; allowing them later
  brings no notification for that version (the chip in the app still shows).
- Every cold start asks GitHub once (`UpdatesViewModel.start`; the found update lives in memory only), as the
  setting's text says.
- `PresenceController`'s 5-second clock runs while the companion could run (enabled, web login, a channel in the
  player, the layer composed), also while it is idle for another reason (stopped, time up, paused).
- Mention and whisper notifications use Android's default lock-screen visibility (private): the text shows on
  the lock screen only when the phone is set to show notification content there.
