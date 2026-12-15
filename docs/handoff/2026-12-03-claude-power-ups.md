# Native power-ups (claude/power-ups)

- ViewerGql.redeemPowerUp covers the five points power-ups with the twitch.tv web token (web client ID) and the
  usual withIntegrity retry. Shapes come from StreamNook (open-source Twitch client, src-tauri/src/commands/drops.rs,
  services/channel_rewards.rs), which uses the Android client ID; we use the web one, so integrity may bite harder.
  - Persisted hashes (with a written-out query if Twitch answers PersistedQueryNotFound): SendHighlightedChatMessage,
    UnlockRandomSubscriberEmote, UnlockModifiedEmote. Written-out only (StreamNook's own text): SendSubsOnlyMessage,
    UnlockChosenSubscriberEmote. Fallback input type names for the first three are guesses by Twitch's naming.
  - Input: channelID, cost, transactionID + message or emoteID (a modified emote's own id, e.g. "123_BW").
  - TRANSACTION_ALREADY_COMMITTED counts as done. Random unlock reads `emote`/`unlockedEmote` if Twitch sends one.
- Emote pickers: emoteVariants (isUnlockable, emote, modifications) from ChannelPointsContext when its answer has
  them, else a written-out PowerUpEmotes query. Both pickers show unlockable ones only (as StreamNook does).
- After an unlock the user's Twitch emotes reload (ChatEmotes.refreshTwitch), so the new one shows in the picker.

Untested (no SDK, no account here): every mutation against Twitch, the web client ID with these mutations, whether
ChannelPointsContext's answer has emoteVariants, Helix showing an unlocked emote at once. Debug log tag "points".
Open: a refusal code we don't name shows as Twitch's code in lower case.
