### Fixed
- Following and Browse: pulling to refresh while a load was running could end the "refreshing" sign of the new
  load early (the cancelled one switched it off).
- Browse: a stream Twitch lists twice among the top streams no longer crashes the grid.
- Battery and data: the home lists are no longer reloaded every two minutes while the app is in the background
  (a stream or a lurk keeps it running), and a channel's title, category and viewer count are only read while its
  screen is shown and the app is on screen.

### Developer
- The debug log line about an integrity check for playback no longer names the channel.
