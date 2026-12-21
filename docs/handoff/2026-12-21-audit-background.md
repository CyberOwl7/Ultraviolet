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

## Fixed in the second pass
- `UltravioletApp.onCreate`: `DebugLog.installCrashSaver` runs before `super.onCreate()`. Hilt builds the injected
  singletons there; a crash in one of them at start was not kept as the last crash.
- `LiveCheckWorker`: on the first check (no `known_live_ids`, i.e. after the switch was turned on) the stream
  alerts are checked silently. `StreamAlerts`' `matched` outlives the switch being off, so turning it on again
  announced every channel matching now (up to 5), while the go-live part deliberately only takes note.
- `LiveCheckWorker`: a failed check returns `Result.retry()` three times (`MAX_RETRIES`, `runAttemptCount`), then
  `Result.success()`. WorkManager doubles the wait after each retry up to 5 hours, and a periodic job in retry
  ignores its interval (`WorkSpec.calculateNextRunTime`), so after hours of failing the next check was hours
  away. Its two log lines and `AppUpdates`' "Installer refused" line carry the exception's class (and Twitch's
  status), not its message.
- `ScheduleReminders.set` runs in `NonCancellable`: the bell's scope (`rememberCoroutineScope` in a list row) could
  end between the WorkManager call and the key list's write, leaving a job without its key or the other way round.
- `PresencePage.create`: `allowFileAccess` and `allowContentAccess` off (as the login pages).
  `PresenceController.pageRun` is `@Volatile` (read on WebView's request thread in `videoSeen`).
- `LiveCheckWorker` + `NotificationPrefs`: the check notes whose live channels `known_live_ids` holds
  (`known_live_owner` in the notifications store: the user ID, or `guest`). When it is someone else's (an account
  change without a logout through `AccountCleanup.beforeLogin`, or a guest who logged in), the check is a first
  check: it takes note, silently, also for the stream alerts. Before, the first check for the new account
  announced every followed channel that was live (5 at most, plus the summary). Installs without the key keep
  their baseline (no silent check after the update). A logout already cleared it (`setGoLiveNotifications(false)`).

Read in the second pass: the manifest and `res/xml`, `UltravioletApp`, `notify/*`, `update/*`, `widget/*`,
`presence/*`, `BackgroundChat`, `MentionAlerts`, `EmoteCacheWorker`, `BackgroundDownloads`, `MultiViewService`,
`VideoDownloadService`, `DataUsage`, the five settings sections, the build file and the R8 rules; and, without
editing, `PlaybackService` (lifecycle, session, listeners, loops), `BackgroundLurk`, `BackgroundPlayer`,
`StreakSaver`, `AutoLurk`, `AutoLurkTile`, `StreakWorker` and `AccountCleanup`. Not read again: `DropFarm` (the
drops, points and streaks audit covered it), the rest of `session/*`, and most of `MainActivity`.

## Needs a device test
- Go-live check with the phone offline for an hour (flight mode, go-live notifications on, 15-minute interval),
  then online again: the next check comes within about one interval ("live-check" lines in the debug log:
  "retrying soon" three times, then "left to the next check").
- Turn go-live notifications off and on again with a category or title alert that matches a live channel: no
  alert at the first check; one when a channel starts matching later.
- Log in to a second account without logging out (expired login, then another account), and log in after
  using the app as a guest with saved channels: the first check posts nothing; channels going live afterwards
  are announced.
- Two or three channels going live in one check: each has its own notification (they carry a group, but the
  summary is only posted above 5; Android 7+ shows them one by one or bundles them by itself).
- "Remind me" on a scheduled stream, tapped while the list reloads: bell and reminder agree after leaving and
  re-opening the page.
- Presence (Settings › Presence) with the app's own web profile on a phone whose WebView supports profiles: the
  hidden page is signed in (the account shows as watching on twitch.tv) and stops 30 seconds after pausing.
- "Live now" widget with the phone offline at its refresh: it shows "couldn't load" and stays so until the next
  refresh (30 minutes) or go-live check; nothing refreshes it when the network returns.
- Background chat keep-alive: leaving the app for a permission dialog or picture-in-picture and coming back
  doesn't make its notification flicker or end the connection.
- A video download waiting for the network (flight mode on while it runs, then off, the app closed): today it
  stays waiting until Downloads is opened (see the first decision below).

## Needs a decision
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
  (nothing looks at the schedule again). The bell (`ui/home/FollowingPage.kt`, `ScheduleReminderBell`) doesn't
  ask for the notification permission on Android 13+: without it the reminder posts nothing while the bell
  shows on.
- The watch-streak check and the phone's sleep, in files of the streaks area (read, not edited):
  - `StreakWorker.doWork` answers a failed check with `Result.retry()` without a limit (the "check again right
    after" run excepted). As in the go-live check before this pass, WorkManager then waits longer each time (up
    to 5 hours) and ignores the 15-minute interval until a check succeeds: after a long outage (the data saver
    cutting mobile data, no DNS) the next streak check can be hours away, and a stream in between is not seen
    live. Proposed: `if (NEXT_WORK_NAME in tags || runAttemptCount >= 3) Result.success() else Result.retry()`.
  - The go-live notifications' quiet hours also hold back the background lurk (`if (quiet) … else lurkStep(…)`),
    as the auto-lurk dialog says: a stream that starts and ends inside them is never lurked and depends on the
    save afterwards. If streaks should be gathered at night too, the lurk has to be taken out of the quiet hours.
  - `lurkStep` does nothing without the notification permission (`if (!canNotify() …) return`). A foreground
    service may run without it (its notification only shows in the task manager), so the lurk could go on.
  - The offline channels are worked through first (one past-broadcast request each on every check, plus up to
    two streak questions), one after the other, and only then is a lurk started for the live ones. With many
    marked channels on a slow line the check can be stopped by Android (10 minutes, or the network going)
    before it reaches the lurk. Starting the lurk first would be the safer order.
  - The check is periodic WorkManager work: in Doze, Android holds it back until a maintenance window, which
    can be hours apart on a phone lying still. `unseen()` finds such a stream afterwards from its past
    broadcast; a channel without past broadcasts or clips is lost.
- `AccountCleanup` (session area): a logout leaves the "Live now" widget showing the old account's channels
  until its next refresh (30 minutes); a `LiveWidget.refresh(context)` at the end of `clearAccountData` would
  clear it. `clearAccountData` stops `StreakSaveService` with `stopService`, which in a very narrow window
  (between `startForegroundService` and `startForeground`) ends the app.
- Web views outside this area that keep file and content access on: `ui/channelpage/ChannelPageScreen.kt` and
  `live/BonusClaimer.kt` (the login pages, the integrity page and now the presence page switch them off).
- A few log lines elsewhere still carry an exception's message, through `DebugLog.describe` or the exception's
  own text (`ui/common/NetworkDiagnostics.kt`, `ui/login/LoginViewModel.kt`'s "Login failed", `di/AppModule.kt`'s
  "Background task failed", `playback/PlaybackResilience.kt`'s "Cause:" line). They pass through `Redactor`, but
  an OkHttp message can hold a host name. Changing `describe` to the class name alone would cover most of them,
  at the price of less to go on in a debug report.
- `PlaybackService`: the 1-second statistics loop and the stall watchdog run as long as the service lives, also
  with nothing playing; a refused foreground start (Android 12+, resumed from a media button in the background)
  goes unnoticed, as no `MediaSessionService.Listener` is set.
- `known_live_ids` (settings store) travels in settings backups: restored on another day it is a stale
  baseline, and the first check announces what is live. The owner key added here doesn't help when it is the
  same account.

## Left as is
- `LiveCheckWorker` with quiet hours' "No checks": a channel that was live before, ended and started again
  during the quiet hours is not announced afterwards (it is still in `known_live_ids`).
- `LiveCheckWorker` saves `known_live_ids` before it posts: a run killed in between loses those notifications.
  Turning the notifications off while a check runs can write `known_live_ids` back (the next switch-on clears
  it again only when it goes through off first).
- `StreamAlerts` has no cooldown: a channel changing its category back and forth is announced each time it
  starts matching. A new rule announces the channels that match it already, by design.
- `UpdateWorker` marks a version as notified also when notifications are not allowed; allowing them later
  brings no notification for that version (the chip in the app still shows).
- `UpdateCheck`: a release tag with a number too large for an `Int` fails the whole parse and shows as a
  network error.
- Every cold start asks GitHub once (`UpdatesViewModel.start`; the found update lives in memory only), as the
  setting's text says.
- `PresenceController`'s 5-second clock runs while the companion could run (enabled, web login, a channel in the
  player, the layer composed), also while it is idle for another reason (stopped, time up, paused).
  `PresencePage.create` builds a `WebView`; on a phone whose WebView package is missing or being updated that
  throws inside composition.
- Mention and whisper notifications use Android's default lock-screen visibility (private): the text shows on
  the lock screen only when the phone is set to show notification content there. A Shared Chat mention can
  notify twice (once per room).
- `EmoteCacheWorker` backs off linearly while the app is in use; `LiveSeen` survives a logout (in the drops
  audit's note already).
- Dead code: `BackgroundDownloads.constraints()` has no caller (`constraintsFor` is used directly); its KDoc
  offers it to later prefetch work, so it stays.
- Start-up: `PlaybackMemoryStore.install` and `NightMode.install` read `SharedPreferences` on the main thread,
  and a few marker files are checked there; small, and needed before the first frame.
- `PlaybackService` holds ExoPlayer's `WAKE_MODE_NETWORK` locks while it buffers, also offline for as long as the
  player keeps trying.
