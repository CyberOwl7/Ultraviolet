# Shoutouts in chat (Hermes `shoutout.<channel>`)

- Neither EventSub chat (channel.chat.notification has no shoutout type) nor IRC carries shoutouts; EventSub's
  channel.shoutout.create needs moderator:read:shoutouts (mods/broadcaster only). Twitch's site reads the PubSub
  topic `shoutout.<channelId>`, type `create`, data {broadcasterUserID, targetUserID, targetLogin,
  targetUserDisplayName, targetUserProfileImageURL (%s size template), sourceUserID, sourceLogin, shoutoutID, …}
  (twitch4j's CreateShoutoutData + its test). LiveExtrasParser.shoutout reads `payload.data`.
- Not tried on Hermes yet (no Twitch access here): whether the topic is accepted anonymously, and the exact
  envelope. If no card appears, the debug log's "Unhandled shoutout message" or the topic being refused says which.
- ChannelViewModel collects LiveStreamEvents.shoutouts inside chatJob (stops when chat is let go) and adds a
  ChatEvent.Notice (kind "shoutout", NoticeCategory.SHOUTOUT, id "shoutout-<shoutoutID>" so repeats dedupe).
  EventRow: "Shoutout to X", megaphone, Twitch purple; tapping goes through LocalUriHandler (ChatLinks: live →
  stream, offline → channel page). Only with Settings › Live events on (as raids/polls).
- Multi-view: MultiChatViewModel collects each room's shoutouts the same way (shared top-level shoutoutNotice).
- Untested on a device (not compiled here).
