# Media notification: incognito Lurk + separate Mute; watch streak only from Twitch's reads (PlaybackService, ChannelChatViewModel)

- Notification buttons: Lurk (BACK slot) uses custom drawables ic_media_lurk_on / ic_media_lurk_off (incognito,
  struck through when off); Close (FORWARD); Mute (OVERFLOW, Media3 ICON_VOLUME_UP / ICON_VOLUME_OFF). Icons show the
  state, display names the action. The Mute icon follows the session player's volume (listener on `host`), so a mute
  in the player screen or by lurking shows too.
- Unmute brings back volumeBeforeLurk, else the level the notification muted from, else the saved slider level (at
  least 0.1). Unmute while lurking clears volumeBeforeLurk, and lurk's muting now runs only on a change of lurk
  (`lurkApplied`), so the sound stays on until lurk is toggled.
- Streak: the provisional "1-stream streak" after WATCHED_AFTER_MS (recordFirstWatch, first_<channel>) is gone; old
  markers are removed on the next count read. Reads: on playback start, at 3, 6 and 10 minutes (STREAK_EARLY_AT_MS,
  skipped for channels with streaks off), then every 5 minutes; plus the existing re-reads after the "kept" bonus.
  recordWatched stays (reminders).
- Decision: an off-state icon for Lurk was not specified; a struck-through incognito mirrors the Mute rule.
- Untested: not compiled here (no Android SDK). Check on the phone: the third (Mute) button appears in the expanded
  media controls on Android 17; the struck incognito renders cleanly; Twitch counts the stream before the 10-minute read.
