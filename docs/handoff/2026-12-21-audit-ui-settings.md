# Audit of UI and settings

Two passes over the home screen, navigation, Settings, the channel screen's shell, the profile screen, the stream
manager and OBS remote, onboarding and the theme. Nothing was built or run here (no SDK): every edit was checked by
reading, so the fixes below still want one build and a look on a phone.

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
- `ChannelViewModel.retry`: the channel lookup isn't started again while one is under way (`loadJob`). Two
  lookups would each join chat, start the emotes and keep their own stream-info loop.
- `ChannelProfileViewModel`: the two debug log lines (page details, suggestions) logged the exception's message;
  now its class name.
- `ChannelPageScreen` (the TV-login approval page): the "stays inside" host check was `endsWith("twitch.tv")`,
  which a host such as `nottwitch.tv` passes too; now `twitch.tv` or `*.twitch.tv`.
- `ChannelProfileScreen` Videos and Clips: the next page is read from a list item of its own below the rows
  (`NextPage`). The effect used to sit inside the rows' item, which is composed as a whole once its top shows, so
  opening the tab read every page there is, one after the other (Clips › All time on a big channel: about fifty
  requests and a thousand rows with their pictures at once). To check on a phone: the tab loads 20, scrolling to
  the end loads the next 20.
- `StreamManagerViewModel.endPoll` / `endPrediction`: the Twitch call sat inside `_polls.update { }`, which runs
  its block again when the state changed meanwhile, and a vote's EventSub update changes it. Ending a poll or
  locking / resolving a prediction while votes came in asked Twitch twice; the second answer is an error, so the
  snackbar said it failed although it had worked. The call is made first now, then stored.
- `StreamManagerViewModel.cancelRaid`: skipped while a raid request is under way (two taps sent two cancels; the
  second one's error was shown).
- `StreamManagerViewModel`: the raid tab's followed and found channels are `distinctBy { id }` (both lists are
  keyed by ID; a stream on two pages of the followed list would crash the tab).

## Needs a device test
- [ ] `AppNav.kt` `onNewIntent` listener (`handleDeepLink`): with a stream in the mini player and a few screens
  open, tap a go-live notification. The comment says the channel "opens on top of what's there"; Navigation's
  handling of an intent without `FLAG_ACTIVITY_NEW_TASK` may clear the back stack first. Check what back does
  afterwards and whether the mini player's stream survives.
- [ ] `ChannelScreen.kt:153-163` with `ChannelViewModel.playbackStarted`: tap a stream card (the stream is
  fetched ahead on press), minimise at once. When the stream was ready before the channel lookup answered, the
  mini player and the media notification show the lowercase login without a picture or title, and nothing
  updates them later. If seen: in `load()` after the user is stored, call `nowPlaying.started(...)` again when
  `nowPlaying.channel.value?.login == login` (the chat view model's collector of `nowPlaying.channel` needs a
  `distinctUntilChanged()` first, see "Outside this area").
- [ ] `ChannelViewModel.load`: switch the network off, open a channel from a stored card, switch it on again.
  The lookup gives up after three tries; when the stream then plays there is no Retry button on screen, so chat
  and badges stay missing until the screen is reopened.
- [ ] `ChannelExtrasRow.kt` `ChannelExtrasViewModel.bind`: a failed "do I follow" read leaves no Follow button
  for the screen's life (no second try).
- [ ] Wide layouts (side pane from 840 dp, two columns from 600 dp): read, nothing proven wrong; not seen on a
  tablet or a foldable.

## Needs a decision
- Logging out disposes `MainNav`, but its back-stack entries' view model stores stay in the activity's
  `NavControllerViewModel`: the old `FollowingPageViewModel`, `BrowseViewModel` and the like keep collecting
  `follows.changes` and saved channels until the activity ends, and a stream manager left in the stack keeps
  its EventSub subscriptions and OBS socket. Either give the `NavHost` an owner that is cleared on dispose, or
  pop the stack before logging out.
- `Thumbnails`: the disk cache key carries the refresh epoch, so each refresh stores new preview files in
  Coil's disk cache, which the emotes share. Either a memory-only policy for previews or their own small cache.
- `NetworkContacts` (Browse › Networking) isn't tied to the account: the list survives logging out and
  switching accounts.
- `BrowseViewModel.refresh`: runs the tag search again every two minutes; a failed top-games read also hides
  top streams that did load (both are awaited inside one update); a search error stays until the next refresh.
- `ChannelProfileScreen` Videos and Clips still draw every loaded row in one list item (not lazily). Fine for a
  few pages; real lazy rows need the lists collected at the screen's top and keyed by ID (`distinctBy`).
- Stream manager, channel points: saving, pausing and deleting a reward have no "busy" state. Two taps on Delete
  show an error for the second; `loadRewards` reads the first 50 open redemptions of each reward only.
- Stream presets (`StreamPresetStore`) aren't tied to the account (the OBS connection rightly isn't).
- OBS remote: the socket (a ping every 10 s) stays up for as long as the stream manager is in the back stack,
  also with the app in the background; `rememberNow` ticks every second on the Overview and Polls tabs then too.
  Disconnect on `ON_STOP` after a while, or leave it (a streamer may want it that way).
- `ObsTab` settings form: `[fe80::1]:4455` (an IPv6 address in brackets with its port) is kept whole as the
  host, which gives `ws://[fe80::1]:4455:4455`. Plain IPv6 and `host:port` are handled.
- `ObsViewModel.loadAll`: when the first read after connecting fails, the tab stays connected but empty (a
  snackbar only); Disconnect and Connect reads again.
- `ObsClient`: the reading loop waits in `_events.emit` once 256 events are queued, while the collector
  (`ObsViewModel.onEvent`) may itself be waiting for an answer that loop reads. Heals after the 10 s request
  timeout; only reachable with a flood of events.
- `UltravioletTheme`: Material You colours and the season are worked out when the appearance changes or the app
  starts; a new wallpaper or a new month shows after a restart.
- `DateTimeSection`: the summary's sample day (18 November 2026) isn't the day in the options' examples (28th).
- Texts in code rather than in `strings.xml`: `SettingsViewModel` messages, "viewers" in `ChannelScreen`, the
  system lines of `ChannelViewModel`, `NetworkDiagnostics`.

## Left as is
- `Follows`: `_changes.value = _changes.value + ...` isn't atomic; every caller is on the main thread today.
- `GqlFollows.mutate` catches `IOException` only; a header that can't be built would escape "never throws".
- DataStore read errors aren't caught in `HomeViewModel`, `ModerationTabGate` and others (the app's general
  pattern).
- `StreamCard` collects the whole avatar map per card, so every card recomposes when one avatar arrives.
- `PinchGrid` reads `SharedPreferences` on the main thread inside `remember` (one small file).
- `MainActivity` reads the appearance with `runBlocking` before the first frame (known, wanted against a flash).
- `FollowingPageViewModel.kt:181` passes a `label` that `readAfterStream` no longer uses (as asked).

## Outside this area
- `ui/chat/ChannelChatViewModel.kt:777`: `nowPlaying.channel.map { it?.login == login }.collectLatest` has no
  `distinctUntilChanged()`; any new `PlayingChannel` for the same login restarts the block.

## Coverage
Every file of the area was read in full in one of the two passes, apart from `SettingsSearchIndex.kt` (generated;
checked by script against the string resources). Resources: no unused string, plural, colour, style, drawable or
layout. Not run or built: every edit was checked by reading only.
