# Multi-view tiles report watched minutes

- `MultiViewModel.reportWatchedMinutes`: counts the seconds each tile's player `isPlaying` (not ended); after a full
  minute, `WatchReporter.reportTileMinute(stream)`. At most `REPORTED_TILES` = 2 tiles (Twitch credits two channels
  at once): heard tiles first, then layout order. A tile's stream (ID, category) is read again every 5 minutes.
- Only while *Report minutes watched* is on and there is a twitch.tv login (`WatchReporter.reporting()`).
- Not counted against the background lurk's two lanes; a lurk running beside the multi-view can make three channels
  report at once (Twitch then credits two of them).
- Untested on a device: whether Twitch credits drops/streaks from these reports (as for the single stream).
