# Smoother ad breaks: warm backup token, wait for the backup at a break's start, no dark overlay

- `AdBlocker.maybePrepareBackup` is now a loop: `BackupStreams.prepare` every `KEEP_WARM_MS` (2 min) while the
  stream plays (blocking on, not ad-free); `prepare` renews the likeliest player's copy once it is within
  `REFRESH_AHEAD_MS` (3 min) of its 8 min TTL. Before, the copy was fetched once at stream start and had expired
  for any break more than 8 min in, so the break's first seconds waited for GQL + usher (the pause at the start).
  Stopped by `reset`, by the policy turning blocking/backup off, and when the stream is ad-free.
- `AdBlocker.process`: the first playlist of a break with unfilled ad slots and no backup yet starts the search and
  waits up to `AWAIT_BACKUP_MS` (700 ms, once per break, `awaitedThisBreak`) on the loading thread, then does the
  inline refresh, instead of handing the player a playlist cut short (which stalled it).
- PlayerBox: `AdBlockedOverlay` (85 % black, full screen) replaced by `AdBlockedNote`, a small pill at the top shown
  only once a Paused break has kept the player buffering for 1.5 s, or with the controls (which also bring the
  "watch the ads" button). The Replaced label ("backup stream 720p") shows only with the controls.
- Untested on a device (this container gets no ads): whether the remaining stutter at a break's start is gone, and
  how long Twitch's backup copy runs behind. Multi-view tiles keep their own notice unchanged.
