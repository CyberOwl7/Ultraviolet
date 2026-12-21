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

## Left as is
- All of the above is read from the code only; none of it ran on a phone. See the device checklist.
- Not written up: `AdBlocker`, `AdFilter`, `LatencyGovernor`, `LiveSpeedControl`, `StreamPrefetch`, multi-view
  tiles, downloads, the video player.
