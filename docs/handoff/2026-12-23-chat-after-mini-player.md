# Chat after the mini player

Chat's "Joining chat… / Connected to chat" lines were there or not at random after coming back from the mini player.
Found by reading the code; nothing ran on a phone.

- `ChannelScreenStores.storeFor` only knew a store once its last screen had been pruned (after the exit animation). The
  mini player shows before that, so tapping it at once made new view models: chat joined again and its lines were gone.
  The same for the playing channel opened from a list while its screen stood covered in the back stack. Both now share the
  store while that channel plays (not otherwise: a covered screen of a stream that ended would come up as offline).
  Two screens can show one `ChannelViewModel` for a moment, so `onShown` / `onHidden` count them.
- "Connected" was only told to whoever caused the join: `AnonymousChat` waits for Twitch's ROOMSTATE, which comes once per
  channel (the chatter flags' reader may have joined it already), and `EventSubClient` told only the collector whose
  request it was. Both now tell every reader, once per connection.
- Chat let go in the background (`BackgroundChat`) and read again now counts as a drop: `ChatFeed.letGo`, then
  "Reconnected to chat" and the gap filled in (`fillGaps(resumed = true)`).
- `ChatList` starts at the newest line instead of the first one, which showed for a frame.

## To check on a phone
- [ ] Minimize and tap the mini player at once, and again after a while: the same chat, no new "Joining chat…".
- [ ] Mini player, then the same channel from Following: the same chat.
- [ ] Settings › Chat › keep connected 5 min; leave the app for longer: "Reconnected to chat" and the missed messages.
