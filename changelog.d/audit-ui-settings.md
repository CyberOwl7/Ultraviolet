### Fixed
- Following and Browse: pulling to refresh while a load was running could end the "refreshing" sign of the new
  load early (the cancelled one switched it off).
- Browse: a stream Twitch lists twice among the top streams no longer crashes the grid.
- Battery and data: the home lists are no longer reloaded every two minutes while the app is in the background
  (a stream or a lurk keeps it running), and a channel's title, category and viewer count are only read while its
  screen is shown and the app is on screen.
- Opening the app from Recents after it was closed (or after the phone restarted) no longer opens the link or
  notification it was first opened with again.
- Two quick taps on a video or clip no longer open two players on top of each other.
- Browse: a stream Twitch lists twice in a tag's results no longer crashes the grid.
- Settings search now also finds: pure black, the sans serif and handwriting fonts, the daily data limit and data
  use, chat highlights and filters, chat text size, 7TV / BetterTTV / FrankerFaceZ, the auto-lurk list, favorite
  channels, stream alert lists, the update token and the backup page.
- A channel's page: Videos and Clips load the next 20 when the end of the list shows, instead of reading every
  page there is as soon as the tab opens.
- Stream manager: ending a poll, or locking or resolving a prediction, while votes are coming in no longer
  reports an error although it worked.
- Stream manager: a channel Twitch lists twice among the followed live channels no longer crashes the Raid tab;
  two taps on "Cancel raid" no longer show an error.

### Developer
- The debug log lines for a failed Moderation tab check, a failed avatar lookup and a failed channel page read no
  longer carry the error's text.
- Tapping Retry on a channel while its lookup is still running no longer starts a second one.
- The TV-login approval page only keeps twitch.tv addresses inside the app.
- The debug log line about an integrity check for playback no longer names the channel.
