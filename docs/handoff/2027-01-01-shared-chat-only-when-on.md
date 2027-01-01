# Shared Chat only shows while it is on

Every chat row that was drawn reported its source channel as a sign of a Shared Chat, also rows from the history, and nothing took
that back without an "ended" event. One message of last night's session was enough for the "Messages from" banner.

- `chat/SharedChatPresence.kt` decides now. Signed in: Helix and the EventSub events; a live message from a channel Twitch didn't
  name only makes the app ask (at most once a minute). Asked again after each reconnect, and every 5 minutes while a session is on.
- Guests, or while Twitch can't be asked: channels that messages arrive from live (`ChannelViewModel.sharedSources`), until quiet for 5-10 minutes.
- Old messages from other channels keep their mark and badges (`channelSeen` only looks the channel up).

## To check on a phone
- A channel that had a Shared Chat earlier, with those messages in its history: no banner, no mark on its own messages.
- A channel in a Shared Chat: "Shared chat" with all channels. When it ends, the banner goes.
