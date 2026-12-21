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
- Go-live notifications: after a long stretch of failed checks (Twitch unreachable, the data saver cutting mobile
  data) the next check comes within one interval again; it could be up to five hours away.
- Watch streaks and auto-lurk: the same for the streak check. After a long stretch of failed checks the next one
  comes within 15 minutes again instead of up to five hours later, so a stream in between is seen live.
- Stream alerts: turning go-live notifications back on no longer announces every channel that already matches a
  category or title alert; like the go-live check itself, the first check only takes note.
- Go-live notifications: logging in to another account, or logging in after using the app without one, no longer
  announces every followed channel that is already live as having just gone live.
- "Remind me" on a scheduled stream: the bell and the reminder can no longer disagree when the list reloads in
  the moment it is tapped.
- Debug report: a crash while the app starts (before its first screen) is kept as the last crash too.

### Developer
- The Twitch presence page's web view has file and content access switched off, like the login pages.
- The go-live check's and the updater's debug log lines name the kind of failure, not its message.
