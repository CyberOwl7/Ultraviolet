# Code check of the Dec 21 batch (single login to wide screens)

Checked: single login and account switch, crash fix, streak chip, TV login (store, interceptor, routing), pronouns
lookup (display left to its own change), translate, data usage and daily cap, watch stats and recommendations,
schedule reminders, followed categories, wide-screen layouts.

## Fixed here
- `AccountCleanup.clearAccountData` clears `TvLoginStore` (logout and `beforeLogin`): the TV token stayed stored
  (unrevoked) after a logout, though `tokenFor` kept another account from using it.
- `TvLoginStore.keepFresh`: an expired token whose refresh fails is validated and dropped when Twitch rejects it.
- `WatchTime`: pending seconds are saved when the switch goes off (collectLatest cancelled `count()` unsaved).
- `SettingsBackup.NEVER` has `schedule_reminders`: restored keys had no WorkManager job behind them.

## Left as is (small, or needs a device)
- "Continue as guest" after an expired login doesn't run `AccountCleanup.beforeLogin`: the old account's web and
  TV logins stay until someone logs in.
- `TranslateText`: `Intent.createChooser` doesn't throw when no app handles PROCESS_TEXT (it shows an empty chooser),
  so the share-sheet fallback is only reached when starting the chooser itself fails.
- `DataUsage` saves once a minute; up to a minute of counts is lost when the process dies.
- Wide portrait channel layout (>= 600dp): stream info under the video doesn't scroll; tall info boxes could clip.
  Not checked on a tablet.
- `TvGqlInterceptor` retries the original request after a 5xx from the TV attempt; `sendCheer` carries a
  transaction ID, so a repeat shouldn't spend twice, but it's unverified against Twitch.
