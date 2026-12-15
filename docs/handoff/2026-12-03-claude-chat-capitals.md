# Chat box capitals; matching volume; custom power-ups (claude/chat-capitals)

- ChatInput's keyboard asks for sentence capitals (KeyboardCapitalization.Sentences); before, it asked for nothing,
  so keyboards started lowercase.
- The user's choice: on for everyone, no setting, knowing that a message starting with a case-sensitive emote
  name (catJAM, lul) needs Shift tapped off first.
- Untested on a device; how much the keyboard honours it is up to the keyboard app.
- Volume: the video player now uses the live player's VolumeControl (made internal in PlayerBox) instead of its own
  collapsing button; the user wanted them to match, with a percentage on both. Videos read and save the same
  PlaybackSettings volume as live streams. Untested on a device.
- Custom power-ups (Bits, Twitch 2026) came in ChannelPointsContext's customRewards with cost 0 and none of the
  Bits fields parseChannelPoints guesses, so they listed as 0-point rewards. Now cost 0 = power-up (a points reward
  can't cost under 1). Logged on the device: the reward has only the usual points fields (cost 0, isEnabled false
  for switched-off ones), no Bits price; the website gets it from another query, not known. The user chose to keep
  "Bits" and Twitch's page for buying (which shows the price); the temporary debug log is removed again.
- The streamer was seeded into ChatterList without a user ID (ChannelAvatars needs one), so their @ suggestion had no avatar until they chatted: now given once the channel user loads.
- Mod user card (ChannelModDialogs) got onDone = {} for the viewer chips, so it stayed open behind the channel page; on a predictive back swipe the ChannelScreen composes again and its ModalBottomSheet took the gesture (card flashed, no back). Now closeUserCard, so Mention/Reply close it too. Each failed swipe also left a back press to spend (one tap of the back arrow per swipe). Untested on a device.
