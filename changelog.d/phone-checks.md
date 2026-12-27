### Fixed
- **Status bar after turning the phone:** the clock and icons stay readable when the app's light or dark theme differs from the phone's.
  Before, they could end up dark on dark, for example after leaving fullscreen.
- **Restoring a copy:** tapping one of the copies under *Settings › Backup & restore* did nothing when the page was scrolled down.
- **Changing the language:** the player's notification, the launcher's "Watch …" shortcuts and the *Live now* widget switch at once.
  The widget's and the shortcuts' texts are now translated; they were always in English.
- **Following at a cold start:** no refresh spinner over the still empty page.
- **Close in the media notification:** the channel on screen offers *Try again* afterwards. Before, neither play nor Reload started the stream again.
- **Downloads waiting for a network** go on once it is there, also when Android has ended the app in the meantime.
- **Back after a go-live notification** or a twitch.tv link goes to the page that was open, also when that was a settings page.
- **Channel pages as a guest** say that planned streams need a login, instead of "No upcoming streams published".
