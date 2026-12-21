# Audit of background services

A first pass over services, workers, the updater, the widget and data usage; it was cut short, so this lists what
was fixed up to then.

## Fixed here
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

## Left as is
- Not written up: `PresenceController`, `ScheduleReminders`, `StreamAlerts`, `MentionAlerts`, `EmoteCacheWorker`,
  the manifest's components and permissions, R8 keep rules, `UltravioletApp` start-up.
