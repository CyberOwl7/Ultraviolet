# Clean-up and review of the whole app

A pass for reuse, simplicity and wasted work, then a code review, over every module.

## Shared interface parts
- `ConfirmDialog` (ui/common) runs `onDismiss` before `onConfirm`: don't use it where dismissing cancels the action
  (`BackupSection`, `LurkSetup`) or opens another dialog (the link reminder in `DropsWindow`).
- `MainActivity` alone sets the status bar's icons. A screen whose top is black calls `LightStatusBarIcons()`, which only
  counts itself in `screensOverBlack`.
- `rememberFullscreenToggle(activity)` is null where Android ignores an app's rotation; callers hide the button then.
- `BackTopBar`, `ChipChoices`, `RemovableChips`, `rememberCopy`, `Browser.openOrTell`, `Loading`, `QuietNote`.
- `strings.xml` has one string for each plain action (`cancel`, `close`, `save`, `try_again`, `refresh`, `delete`,
  `load_more`, `undo`, `share`): use those before adding one for a screen.
- `SettingsSearchIndexTest` reads the sources and fails when a settings row is missing in `SettingsSearchIndex`.

## Helpers new since then
- `catching { }.orElse { e -> }` (`core/twitch`, `Catching.kt`): like `runCatching`, but a cancellation goes through.
- `ChannelDirectory.userOnceReachable(login)` waits for Twitch instead of giving up after one failed lookup.
- `rememberNow()` / `secondsLeft()` (`ui/common/Now.kt`) for anything that counts with the clock.
- `Player.stoppedOnPurpose` (`playback/LiveSeeking.kt`): check it before any reload the user didn't ask for.
  `PlaybackResilience.reload/restart` leave a paused stream paused unless called with `play = true`.
- `ensureNotificationChannel` and `openInApp` (`notify/Notifications.kt`).
- `LiveBannerState.follow(live, channelId)`: events plus what is running already, read again after a gap in the events.
- `TextFieldValue.withoutSent(text)`: after a send, what was typed on stays.
- `key to value` on a `Preferences.Key` is DataStore's own `Preferences.Pair`: it can't be destructured, use `putAll`.

## The review
About 70 findings, all older than this pass; nearly all fixed (the changelog fragment groups them). How some work now:
- **EventSub:** a type Twitch refused or already has (409) counts as answered, so `Subscribed` comes; a later subscriber of a
  refused type is told `Failed` as well.
- **7TV:** a live change also goes into `EmoteRepository`'s memory. A switch of the active set keeps the old emotes until the
  new ones are read (tried four times).
- **Chat filters:** `ChatFilterRules.slow` refuses a repeated group with a repeat inside. Android's regex can't be interrupted, so a
  time limit wasn't possible.
- **Stacked redemptions:** a line keeps all its messages (`ChatLine.Message.stacked`); one deleted leaves the others up.
- **Banners:** a poll goes 30 s after its time when its end was missed; a prediction or pin with the next snapshot.

## Left as it is
- `StreakSaver`: a save that plays a past broadcast in the background sends no watched-minute report for it, so Twitch may not
  count it. The report's format for past broadcasts isn't documented and couldn't be tried here.
- `StreakWorker`: a missed stream still waiting for its save is dropped when the channel goes live again. Keeping it needs a
  second stored session per channel.
- `drops_notes.json` stays after a logout (it is tied to its account and not shown to another).
- Quiet hours are always shown in 24-hour form.

## To try on a phone
Nothing of this ran on a device; type check, tests and the build only.
- Both logins (the app's and twitch.tv's), logging out and in with another account.
- Back while typing after a rotation; typing on while a message is sent (slow network); the emote picker, emote details, and
  favorites from an existing install.
- Pause, then switch Wi-Fi off and on; leave with "Stop"; unmute by button and by gesture; the mini player's play and pause.
- Multi-view: layouts, chat hidden and shown again, flight mode on and off, data saver on mobile data with "Play anyway".
- Stream manager: countdowns, the mod bar's menus, Info and Polls opened without a network.
- Watch time after playback stops, reward and power-up rows, pronouns after a cold start, a lurk that loses the network,
  Stop on the streak-saving notification.
- A backup restored on a phone with go-live notifications on; update notifications.
