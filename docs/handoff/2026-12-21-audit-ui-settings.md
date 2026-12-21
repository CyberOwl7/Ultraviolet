# Audit of UI and settings

Two passes over the home screen, navigation, Settings, the channel screen's shell, the profile screen, the stream
manager and OBS remote, onboarding and the theme. Nothing was built or run here (no SDK): every edit was checked by
reading. This note is kept up to date while the second pass runs.

## Fixed in the first pass
- `BrowseViewModel.refresh`, `FollowingPageViewModel.refresh` / `loadActivity`: a run counter; only the newest
  load's `finally` clears `refreshing` / `activityLoading`.
- `BrowseViewModel.refresh`: top streams `distinctBy { it.id }` (the grid is keyed by stream ID).
- `HomeScreen`: the two-minute reload skips while the process isn't `STARTED` (ON_RESUME reloads old lists).
- `ChannelViewModel.refreshStreamInfo`: waits until the screen is shown (`shown` is a flow now) and the process
  is `STARTED` before each read.

## Fixed in the second pass
- `MainActivity.onCreate`: an intent with `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` and no saved state (the app
  reopened from Recents after back closed it on Android 8-11, or after a restart of the phone) loses its link and
  extras before anything reads them. Android hands over the task's first intent then, so the channel, clip,
  whisper window, drops window or update note of that old link or notification opened again, and a
  twitch.tv/activate link went to the browser again.
- `AppNav` `openVideo`: nothing happens when that video's player (same kind, ID and start time) is already on
  top. Two quick taps on a video, or two `FollowingPage`s composed during a swipe when a streak save found its
  past broadcast, stacked two players.
- `GqlTagStreams.parse`: each stream once (`distinctBy { it.id }`); Browse's tag results are keyed by stream ID.
  Test in `GqlTagStreamsTest`.
- `SettingsStore`: `blockAds`, `keepPlayingDuringAds`, `proxy`, `supportedChannels` and `goLiveNotifications`
  are `distinctUntilChanged`. The same file holds `known_live_ids`, which `LiveCheckWorker` rewrites on every
  check, so every collector (the channel screen's ad settings, the multi-view's) got the unchanged value again.
- `SettingsSearch.EXTRA`: settings that were on a page but not found by the search (pure black, sans serif and
  handwriting fonts, the daily data limit and data use, chat highlights and filters, chat text size, 7TV / BTTV /
  FFZ, the auto-lurk list, favorite channels and stream alert lists, the update token, the backup page, the
  scripts warning). Checked the other way round too: no index entry points at a string that is used nowhere else.
- Debug log: `ModerationTabGate` and `ChannelAvatars` logged the exception's message; now its class name.

## Needs a device test

## Needs a decision

## Left as is

## Not read yet (second pass still running)
- `ChannelScreen`, `ChannelViewModel`, `LiveInfo`, `StreamInfoPanel`, `StreamInfoSwipes`, the profile screen,
  the stream manager and OBS remote, onboarding, theme, `HelixStreamManager`, `StreamEvents`.
