### Fixed
- Settings › Scripts: tapping Save while a script list was still downloading, then leaving Settings, could lose the
  edited list addresses. Both texts are now stored at once, before anything is downloaded.
- Watch streaks: when a channel went offline about ten minutes after you opened it and came back a little later, the
  new stream could be noted as watched although it had only just started.
- Watch streaks: a background save that finished while a check was running could be taken as failed and played again.
- Logging out while the Android TV login was being renewed could leave that login stored on the phone.

### Developer
- One `Player.stoppedOnPurpose`, `appOnScreen()` and `DebugLog.kind(e)` instead of a copy at each use; the
  counters that guarded the loading flags in Browse and Following, and the count of emote info hosts, are gone.
- The debug log's `/me` line names the outcome in release builds too (it showed a shortened class name).
