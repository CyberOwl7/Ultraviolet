### Fixed

- Claiming the channel points bonus, redeeming a reward, sharing a watch streak or changing chat identity no longer
  closes the app when the network drops at that moment (or the data saver cuts it, or Twitch answers with a broken
  page): it shows as a failed attempt.
- A background task that fails no longer takes the whole app down: it ends alone and goes to the debug log.

### Changed

- Settings backups leave out user scripts (Settings › Scripts). They run inside twitch.tv pages where you are signed
  in, so a backup file from someone else could have carried in scripts that read your twitch.tv login. Add them again
  by hand after a restore.
- Debug reports also hide GitHub tokens and web tokens (JWTs, Twitch integrity tokens).
