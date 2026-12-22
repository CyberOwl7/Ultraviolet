### Changed

- **One login sets up everything.** Right after logging in, one more tap on Twitch's Authorize also connects the TV
  login, so redeems, bonus and drop claims, follows and cheers don't ask for anything later. After a login through the
  browser, the same step takes the twitch.tv sign-in that streaks, drops and ad-free viewing need. It can be skipped.

### Fixed

- A request Twitch refuses for another reason than an expired login no longer uses up the login's refresh token, which
  works only once: one less way to be logged out.
