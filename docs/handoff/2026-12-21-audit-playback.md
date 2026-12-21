# Audit of playback and ad blocking

Two passes. The first covered `PlaybackService` and `PlaybackResilience`; the second the ad blocker, the playlist
and latency code, the audio sink, multi-view, the video player, downloads and the player's settings. Everything is
read from the code: nothing here was built or run, so each fix is listed with what to try on a phone.

## Fixed here
- `PlaybackResilience.onPlayerError`: the delayed retries return when `player.playerError` is null after the wait
  (someone prepared or stopped the player meanwhile); `restart` calls `play()`, which started a stopped stream.
- `PlaybackResilience.followNetwork`: a player that is idle with its item and without an error was stopped on
  purpose; the network coming back leaves it alone.
- `PlaybackResilience.reload` / `withFreshUrl`: after the fetch, nothing is loaded when the player's item is
  another channel's by then.
- `PlaybackService`: `stoppedOnPurpose` (idle, item kept, no error). An ad-blocker switch in that state only
  sets the other copy's item (no prepare); the after-break restart is skipped; `freshUrl` sets the ad-free answer
  only for the channel still playing.
- `PlaybackService.EngineListener`: `switcher.cancel()` when the playing player goes idle without an error and
  when another item is set from outside. A second player loading a copy handed itself over with the old player's
  `playWhenReady`, which restarted a stopped stream or replaced a newly opened channel.

## Fixed in the second pass
- `AdBlocker.startBackup`: the backup copy's playlist is no longer polled (every 0.5 s during a break, 1.5 s
  otherwise) while the player loads no playlists (`playerIdle`: none for `PLAYLIST_IDLE_MS` = 10 s). A stream paused,
  stopped or ended during an ad break left `adBreak` set, so the poll ran until another channel was opened.
- `AdBlocker.watchMainStream`: a check that was cancelled during its (blocking) request no longer acts on the
  answer (it could switch back a backup that was switched to after a reload); a request that fails outright (no
  answer at all) is tried again, and only `WATCH_FAILURES` = 3 in a row switch back. An HTTP error still switches
  back at once (the main stream is gone or its token ran out).
- `AdBlocker`: `watchJob`, `otherCopyJob` and `lingerJob` are `@Volatile` (set on loader and IO threads, cancelled
  from the main thread).
- `CatchUp.desiredSpeed`: `coerceIn(1.02, maxSpeed)` threw `IllegalArgumentException` for a maximum of 1.01 (the
  Settings slider goes in hundredths), on Media3's playback thread, whenever playback fell behind: a player error
  and a reload each time. The lower bound is now `min(1.02, maxSpeed)`. Test in `PlaybackTimingTest`.

- `MultiViewModel.switchTo`, the `restarts` handler and `load`: a tile that was stopped with its stream kept
  (`stoppedOnPurpose`: the notification's Stop, leaving the app set to stop, the data saver) or whose stream ended is
  no longer prepared by a backup-copy switch, an after-break restart or a load that finished late. `stop()` leaves
  play-when-ready on, so `prepare()` alone started it again: a stopped tile played on in the background without the
  foreground service, or loaded on a metered network. The copy's item is still set, so `onBack` and the data saver
  start the right one.
- `MultiViewModel.newTile`: an ad break's own playlists no longer reach `LiveSpeedControl.observeMediaPlaylist`
  (`duringBreak`, as `PlaybackService.rewritePlaylist` does): they have no prefetch segments, so each break moved
  the tile's latency target up and back.
- `MultiStreams.edit`: the setup is read inside the DataStore transaction (`read(Preferences)`), not before it. Two
  edits at once (two quick taps, a raid followed while a tile is added) both started from the same setup and the
  second undid the first. `reset()` takes its "before" inside the transaction too.
- Log lines: `PlaybackResilience.onPlayerError` logged the cause with its message, `VideoPlayerViewModel.load` the
  first 120 characters of the exception's message (both can hold a URL with the stream's token). The class name only now.

## Needs a device test
- [ ] Ad break filled by a backup copy, then pause for more than 10 s, then play: the copy is still current, or the
      stream comes back at the break's end (`AdBlocker.playerIdle`, `startBackup`).
- [ ] The same in a break that is cut (no backup): after the pause the search for a backup goes on.
- [ ] On a backup copy with a flaky network (toggle airplane mode for 2 s): the copy keeps playing; with the main
      stream really gone (stream ended in the break) it still switches back (`AdBlocker.watchMainStream`).
- [ ] Settings › Playback › catch-up speed at 1.01: a stream that falls behind catches up slowly and nothing reloads
      (`CatchUp.desiredSpeed`).
- [ ] Multi-view, a tile on a backup copy: press Stop in the notification before the break ends. Nothing plays
      after the break; back in the app every tile starts at live (`MultiViewModel.switchTo`).
- [ ] Multi-view with the data saver set to stop streams, on mobile data: add a tile, press Try again on one.
      Neither loads; on Wi-Fi all start.
- [ ] Multi-view, another screen on top (a channel opened from a tile) while a tile's stream comes up again: back
      on the multi-view the tile plays (it is no longer loaded while covered).
- [ ] Multi-view on screen, Stop pressed in the notification shade, then Try again on a failed tile: it now stays
      stopped like the others until the app is left and opened again (before, that one tile started alone).
- [ ] Multi-view: remove two tiles in quick succession, add one and tap another's speaker at once: every change
      lands (`MultiStreams.edit`).
- [ ] Multi-view, an ad break on a tile: its latency note after the break is where it was before it.

## Needs a decision
- `ResilientLoadErrorPolicy.getMinimumLoadableRetryCount` (`Int.MAX_VALUE`) with `WAKE_MODE_NETWORK`
  (`PlaybackService.kt:347`, `MultiViewModel.kt:630`): without a network a playing stream retries every 5 s for as
  long as it is left, holding the wake and Wi-Fi locks. A limit (say 10 minutes offline in the background, then
  stop with "Try again") would bound it.
- `PlaybackService.onDestroy` (`:942`) doesn't call `adBlocker.reset()`: the ad blocker is a singleton with a scope
  of its own, so a backup search or main-stream watch can outlive the service. The idle check above now stops the
  polling after 10 s; a reset there would end it at once. Not done: the service is a hotspot and `reset()` also
  clears the break the channel screen may still show.
- `AdBlocker`: `adBreak` stays set while the stream is paused or stopped in a break (the note stays on the player
  until the next playlist); the main-stream watch (every 2 s) keeps asking while the player is paused on a backup
  copy, until the break's end.
- `PlaybackService`: `publishStats` (`:764`, every second) and `watchForStalls` (`:528`, twice a second) run for
  the service's whole life, also with nothing playing. Gating them on `isPlaying` or the item saves main-thread
  wake-ups in the mini player's paused state.
- `PlayerBox.kt:192`, `:367` and `MiniPlayer.kt:250`: the play buttons call `seekToDefaultPosition()` before
  `play()`, which is Media3's default position (the item's target from when it was set), and the service seeks to
  the current latency target only after a pause of more than 3 s. A short pause can so resume a little off target.
- `DataSaver` (`DataSaverSettings.kt:143`, `:158`): `prefs` starts as "off" until the stored setting is read, so
  with "cut the connection" set, requests in the first moments of a cold start on mobile data go out.
- The video player ignores the data saver (no stop on a metered network, no bitrate cap, no audio only);
  `MeteredAction.StopStreams` names the live players only. Video downloads (`VideoDownloads.manager`) run on any
  network too: a download of several GB goes on over mobile data when Wi-Fi drops.
- `VideoPlayerViewModel`: a player error (three failed loads, about 3 s without a network) shows "couldn't play"
  with Try again; no waiting for the network as live streams do. Try again resumes at the same place.
- Log lines with a video's ID or a clip's slug (`VideoPlayerViewModel.kt:158`, `:183`, `:210`, `:252`, `:282`): a
  slug names the clip. Whether IDs count as names for the debug log is to be decided; left in.
- `StreamSource.kt:133`: the "Proxy didn't work" chat note carries the exception's message (it can hold the
  proxy's address). Shown to the user only, not logged.
- Settings › Playback: the token proxy's password is kept as plain text in the app's settings store.

## Outside this area (read, not changed)
- `streaks/BackgroundLurk.kt:270-276` (the lurk's player): on a player error it calls `exo.prepare()` alone, counts
  errors for the whole lurk (`errors` is never set back) and ends as Failed after the fourth, which also bars the
  stream for 30 minutes (`FAILED_PAUSE_MS`). The player has Media3's default load policy (three tries, about 3 s),
  no fresh URL and no seek back to live. So a network gap of 15 to 20 s (Wi-Fi handover, Doze), falling out of the
  live window, or any error after the playlist token ran out (about 20 minutes) ends the lurk and skips the stream
  for half an hour, which can be the rest of a short stream. Proposed: `exo.seekToDefaultPosition()` before
  `exo.prepare()`; `errors = 0` once it has played a minute since the last error; from the second error in a row
  `resolve(lane.stream)` and `exo.setMediaItem(...)` with the fresh URL before `prepare()`; build the player with
  `.setLoadErrorHandlingPolicy(ResilientLoadErrorPolicy(onNetworkError = {}))` on its `DefaultMediaSourceFactory`
  (`:195`) so that a network gap is waited out instead of becoming an error; while `NetworkMonitor.current().online`
  is false, don't count errors.
- `streaks/BackgroundPlayer.kt:30-35`: `capacity()` takes one lane off for the app's own stream
  (`nowPlaying.channel`), but not for multi-view tiles, which play in the view model and are credited before
  lurks (`WatchReporter.RANK_TILE` < `RANK_LURK`). With two or more tiles playing, background lurks still start,
  use data and are never credited. Proposed: inject `MultiStreams` and count `min(tiles, MAX_CONCURRENT)` lanes as
  taken while `playing.value` is true.
- `streaks/WatchReporter.kt:129`: the counting loop wakes every second (with a hop to the main thread) while any
  player is registered, also a paused or stopped one (the main player is registered for as long as a channel is
  set). Proposed: wait on a "something plays" signal, or lengthen the tick while no `playing()` is true.
- `multi/MultiViewService.kt`: nothing found.
- `downloads/VideoDownloadService.kt`: a `dataSync` foreground service is limited to 6 hours a day from Android 15;
  whether Media3 1.11's `DownloadService` stops itself in `onTimeout` wasn't checked. To try: a download left
  running for more than 6 hours.
- `background/BackgroundDownloads.kt`: nothing found.
- `ui/channel/ChannelViewModel.kt:524`: `onShown` resets the ad blocker while the last channel still plays until the
  new one loads; a playlist of the old stream processed in between starts a search for it that the next reset
  ends. Harmless as far as read.

## Left as is
- `AdBlocker`: narrow races left alone (a cancelled backup search that sets `backup` after `stopBackup`,
  `misses++` at `:385` from two threads, the check-then-act in `switchToBackup` at `:463`, a playlist of the old
  stream being processed during `reset()`). Each costs at most one extra request or one late switch.
- `BackupStreams`: tokens cached by channel and player, not by account (noted before; they are anonymous tokens).
- `AdFreeBenefits.lookup`: two lookups for the same channel at once aren't joined.
- `NetworkMonitor.state` (`:69`): after `WhileSubscribed` stops, the next subscriber sees the last value for a
  moment; `current()` asks the system directly and is what decisions use.
- `PipController`: the source-rect hint isn't cleared when the video surface leaves the screen.
- `FrameDrops` counts its window with the wall clock; `SleepTimer` with `delay` (it pauses in deep sleep, so the
  timer can run late with the screen off and nothing playing).
- `VideoPositions.save` reads `prefs.all` on each save (every 10 s while a video plays).
- `RewindViewModel` (`Rewind.kt:62`): the injected `context` isn't used.
- `MultiViewModel.followInfo` (`:485`): when the channel lookup fails, the tile has no title, viewers, stream-down
  or raid handling until Try again.
- `VideoDownloads.freshUsher` (`:88`): `runBlocking` on the loader thread swallows an interrupt (a cancelled
  download makes one more request before it stops). `start` picks the variant from one copy of the master playlist
  and the downloader reads another; the order of the qualities is taken to be the same.
- The video's gear menu shows a download's progress as of the last state change (only the Downloads list polls).
- `VideoHud`: reads the player's state in composition (`ended`, the buffered position); it recomposes with the
  playing state, which changes at the same moments.
- Checked and found in order: `AdFilter` (cutting and writing out, empty and CRLF playlists), `PlaylistTail` and
  `LowLatencyPlaylist` on ended playlists, `ServerClock`, `LatencyGovernor`'s bounds, `ProgramTimeDrift`,
  `SyncedAudioSink`'s buffers on a format change, flush and reset, `StreamSwitcher`'s hand-over order,
  `StreamPrefetch` (30 s, keyed by login and proxy) and `PrimedPlaylists`, `CallPause` and `NetworkMonitor`
  unregistering, the tiles' release on removal and in `onCleared`. The Authorization header goes to gql.twitch.tv
  only: never to usher, the playlist proxy or (with the token proxy) with the user's token.
- Not read: `ui/channel/ChannelScreen.kt` (searched for the ad blocker's and the player's calls only),
  `ChannelViewModel.kt` beyond its playback parts, `PlaybackSettingsSection.kt` beyond the speed slider, the first
  lines (imports) of a few UI files, `MultiChatPanel`, `MultiChatViewModel`, `MultiUserCard`,
  `ChatReplayController`, `IntegrityGrabber`.
