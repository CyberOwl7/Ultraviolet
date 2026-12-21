# Cleanup and code review of the changes since the batch code check (#47 to #58)

Checked: hide pinned message, favorite rewards, and the ten audit changes. By reading only; nothing ran on a phone.

## Fixed here
- `UserScripts.save` stores rules and list addresses in one edit, then rebuilds in the app scope (`setRules` waited for
  a running download before `setSources` was written, in a scope that ends with the screen).
- `ChannelChatViewModel.followPlayback`: the "watched" read is repeated only when it failed, not when Twitch says the
  channel isn't live (it recorded the next stream).
- `StreakWorker.missed`: `savingChannel` is looked at before the record is read.
- `TvLoginStore`: a mutex around replacing and removing the login; removed in memory before the write.

## Left as is
- `PlaybackResilience.onPlayerError`: the delayed retries aren't cancelled by "Try again". When that load fails too
  within the wait, the old retry restarts early, next to the new one. One owned `retryJob` would replace both checks.
- `AccountCleanup.clearAccountData` waits for lurks by watching `sessions` and stepping behind the main thread. A
  `BackgroundLurk.stopAllAndWait` that joins the lanes' jobs would not depend on how `run` ends.
- The go-live baseline (`SettingsStore`) and its owner (`NotificationPrefs`) sit in two stores, written one after the
  other. An interruption between them is harmless (the next check counts as a first one).
- `TokenCipher.key()` asks the Keystore on every call. Keeping the key would save a few lookups at start, but a
  Keystore restart could leave a stale handle.
- Class names in the debug log are shortened in release builds; `Follows`, `Drops` and one line in
  `ChannelChatViewModel` still log an app class by name.
