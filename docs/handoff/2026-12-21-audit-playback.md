# Audit of playback and ad blocking

A first pass over `PlaybackService` and `PlaybackResilience`; it was cut short before the ad blocker, the latency
code, multi-view and downloads were written up, so this lists what was fixed up to then.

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

## Second pass: still being written
