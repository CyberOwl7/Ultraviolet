### Fixed

- Logging in with another account after Twitch ended the previous login by itself (expired or revoked) no longer
  keeps the previous account's twitch.tv login, watch streaks, follows and lurks: they are cleared first, as at a
  logout. Before, a login approved in the browser could cheer, follow and play ad-free as the old account.
