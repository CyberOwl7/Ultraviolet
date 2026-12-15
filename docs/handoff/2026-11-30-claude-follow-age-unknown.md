# Viewer card: follow info is mod-only (ChannelChatUi viewer card)

- Report: in channels the user doesn't moderate, every viewer card said "Not following". Twitch stopped sharing
  follows with non-mods (user's note); the viewer card's anonymous GQL `user.follow(targetID)` comes back null, which
  the card read as not following. Mods get the mod card (ChatModHooks.onUser), which reads Helix
  channels/followers with the mod scope: unchanged, its "Not following" is real.
- Now: no date on the viewer card shows "Follow info is only visible to the channel's mods"; a date, if Twitch ever
  returns one, still shows; a failed request still shows "Follow age unknown". The query stays (cheap, one per card).
- Untested: not compiled here (no Android SDK).
