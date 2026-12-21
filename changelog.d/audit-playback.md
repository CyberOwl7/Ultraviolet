### Fixed
- A stream that was stopped on purpose (leaving the app or closing the picture-in-picture window with "stop" set,
  the data saver) no longer starts playing again by itself when the network comes back, when a retry that was
  waiting runs, or when the ad blocker changes copies or finishes a break.
- Opening another channel while the app was fetching a fresh link for the last one no longer puts the last channel
  back; a second player still loading a copy of the old stream is thrown away instead of taking over.
- A retry after a playback error is dropped when the stream was already loaded again meanwhile (Try again, another
  channel), instead of interrupting it.
- A catch-up speed limit of 1.01 (Settings › Playback) no longer makes the stream reload each time it falls behind.
- With ads filled by a backup copy, one failed check of the main stream no longer throws playback back into the
  ads; it takes three in a row, or Twitch saying the stream is gone.
- The ad blocker no longer keeps fetching the backup copy's playlist while the stream is paused, stopped or over
  during an ad break.
- Multi-view: a tile that was stopped (the notification's Stop, leaving the app set to stop, the data saver) no
  longer starts again by itself when its ad break ends, a backup copy is found or its stream comes back.
- Multi-view: two changes made at almost the same moment (removing two streams, adding one while a raid is
  followed) no longer undo each other.
- Multi-view: an ad break no longer shifts a tile's latency target for its duration.

### Developer
- The debug log no longer includes the text of a playback error's cause or of a video's loading error (class names
  only).
