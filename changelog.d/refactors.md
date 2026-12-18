### Changed
- **Watched minutes:** one counter now reports the minutes of the main player, multi-view tiles and background lurks,
  and credits at most two channels at once across all of them (what you watch first, then the lurks). Before, each
  player reported on its own and only the multi-view kept to two.
- **Notes over the player** keep clear of the controls by their measured height instead of a fixed guess.
- **OBS remote** loads its state in one go on connecting (faster over a VPN or a remote OBS), and no longer asks OBS
  twice after a scene, studio-mode or transition change.
- **Drops:** the bar under a channel's chat stops asking Twitch while the channel screen isn't shown.

### Developer
- `WatchReporter.track()` is the one registry for players that can earn watched minutes; `watching` tells Drops
  whether anything plays.
- `ViewerCards` (load, block) and the card's header, facts and history parts are shared by the single-stream and
  multi-view chats.
- `HiddenWebView.attach`, `canPostNotifications`, `NotifyPrefs.inQuietHours` replace copies in several files.
- A drops lurk's campaign is stored on its lurk session (`Session.tag`), not in a side map.
