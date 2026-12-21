# Favorite rewards (2026-12-21)

The rewards sheet has a star on each reward (favorite in this channel) and a **Favorites only** switch.

- `channels/FavoriteRewards.kt`: own DataStore `favorite_rewards` ("channelId:rewardId" entries, and the channel IDs
  with the switch on). It is part of a settings backup and stays after a logout, like the other display choices.
- The switch is per channel, not global, so a channel without favorites never opens on an empty list.
- Favorites whose reward is gone or disabled stay saved: streamers often turn rewards off and on again.
- Only the Rewards tab: power-ups can't be starred.

Untested on a device.
