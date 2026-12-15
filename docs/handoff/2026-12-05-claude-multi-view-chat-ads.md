# Multi-view: earlier messages, clip previews, ad-break notice

- Chat: MultiChatViewModel loads ChatHistory per room (50 each, Settings › Chat sources), waits up to 3 s for that
  room's emotes, gives blank channelIds the room's (the panel filters lines by room), and rebuilds one "Earlier
  messages" block at the top from the current historical lines + the new ones, sorted by time, at most 150.
  Clip previews: rememberClipPreviewSlot() as messageExtra (Settings › Chat › Clip previews).
- Not done (not a clean fit for several channels at once): user/badge cards (tied to ChannelChatViewModel),
  reward names/power-up prices (per-channel points data), polls/predictions/pins/hype/raids, points, chat box
  extras. Shoutouts: in #142's branch for multi-view too.
- Ads: tiles cut ads out and have no backup copy (AdBlocker is the single stream's singleton). rewrite() now notes
  per tile whether the newest segment is an ad (scan.adSegmentUris; older ad segments linger in the window after a
  break) and its end (adBreakEndsAt); the tile shows "Ad break blocked / back in about N s" over black, also while a
  pre-roll keeps it loading. Backup copies for tiles were rejected for now (big change to AdBlocker).
- Untested on a device (not compiled here).
