### Fixed
- Backup & restore: a restore is only put in place once you confirm it. Before, closing the app while the question
  was showing restored the picked file at the next start anyway; and a backup file that breaks off halfway no
  longer leaves part of itself waiting to be restored.
- Login: after logging out (or Twitch ending the login) the login screen offers the login again instead of showing
  a spinner; back from guest mode it starts over too.
- Login: waiting for the approval goes on when Twitch answers a check with a server error or "too many requests",
  instead of ending the login with an error.
- A stream no longer waits forever to start when the stored twitch.tv login can't be read.
- Logging out no longer waits for Twitch to answer before the TV login is gone from the phone, and a TV login
  refreshed in that very moment doesn't come back.

### Security
- The web views for the login and for the integrity check have no access to the phone's files or to other apps'
  content.

### Developer
- Debug log and reports: the piece of a server's answer that a JSON parse error quotes is hidden; a script list
  that didn't load logs its status only (the error's text named its address); the integrity line names no channel;
  the login result is spelled out (a class name is a letter in release builds).
