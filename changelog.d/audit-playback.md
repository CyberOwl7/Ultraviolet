### Fixed
- A stream that was stopped on purpose (leaving the app or closing the picture-in-picture window with "stop" set,
  the data saver) no longer starts playing again by itself when the network comes back, when a retry that was
  waiting runs, or when the ad blocker changes copies or finishes a break.
- Opening another channel while the app was fetching a fresh link for the last one no longer puts the last channel
  back; a second player still loading a copy of the old stream is thrown away instead of taking over.
- A retry after a playback error is dropped when the stream was already loaded again meanwhile (Try again, another
  channel), instead of interrupting it.
