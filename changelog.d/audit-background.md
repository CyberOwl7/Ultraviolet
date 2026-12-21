### Fixed
- The background chat, multi-view and streak-save notifications each have their own slot: they shared one number,
  so one could replace another's while both ran.
- Multi-view: stopping it in the moment its background playback was starting could close the app (Android ends an
  app whose service is stopped before it showed its notification).
- Updates: closing Settings during a check no longer leaves "Checking…" with no button, and closing it during a
  download no longer throws the finished download away; a failed download removes its half file, and install
  sessions left by earlier tries are cleared.
- Updates: the confirmation to install is only opened while the app is on screen; otherwise it comes as a
  notification (Android dropped it without a word when the app was in the background).
- "Live now" widget: shows followed channels also when Android started the app just to update it (the login was
  still being read), and the go-live check fills it with what it just read instead of asking Twitch again.
- Data usage: the day's file is written only when something was counted, not every minute while the app idles.
