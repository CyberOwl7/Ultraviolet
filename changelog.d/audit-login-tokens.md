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

- Login: the app no longer logs you out by itself when a screen is closed in the very moment the login is being
  renewed with Twitch (the renewed login was thrown away half-way, and Twitch accepts each renewal only once).
- A stored login that can't be read at all shows the login screen instead of an endless loading screen.
- Logging out (or logging in with another account) while a background lurk runs no longer leaves that lurk's
  minutes in the watch streak records of the next account.
- Settings › Scripts: a script list that isn't valid JavaScript no longer switches off your other rules for the
  same pages, and saving rules while lists are still downloading keeps the rules you just saved.

### Security
- Settings › twitch.tv login: leaving the sign-in page always removes what it stored, also when you leave while
  the sign-in is still being checked.
- Only web links (http, https) are handed to the browser.
- The integrity token test: a token forgotten at logout (or when the test is turned off) is no longer written back
  by a save that was still on its way.
- The web views for the login and for the integrity check have no access to the phone's files or to other apps'
  content.

### Developer
- Debug log and reports: the piece of a server's answer that a JSON parse error quotes is hidden; a script list
  that didn't load logs its status only (the error's text named its address); the integrity line names no channel;
  the login result is spelled out (a class name is a letter in release builds).
- The debug report is put together off the main thread; the login's refresh and validation log lines carry the
  status or the kind of failure, not the error's text.
