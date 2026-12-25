# Chat in step with the video, slow mode countdown, one moderation queue

Chat waits while the video is behind, the send button counts down slow mode and brings back sent messages, and one list has
the queues of all moderated channels. Not run on a phone or against Twitch.

## Chat in step with the video
- `ChatDelay` (core) turns "how far behind is this player" into a wait. Usual is 4 s (8 s without low latency); it starts at
  3 s more than that, ends below 1.5 s and never exceeds 60 s. While the picture stands still it keeps the last answer for
  10 s. Paused by hand: no wait, since play goes on at live.
- The recording that fills an ad break has the times of the live segments, so the latency looks normal there.
  `Splice.recordingBehindMs` says how much older it really is (20 s when not known).
- `VideoLateness` asks the player (one in the playback service, one per multi-view tile) and tells `ChatDelays`; the chats hold
  events in `HeldChat`. Not held: the user's own messages, connection notes, and any chat the user moderates, because a
  moderator has to see messages at once.
- What still waits when a channel is closed goes to the phone's log at once.

## Slow mode and sent messages
- `SlowModes` learns the seconds from the chat settings event, and from Twitch's refusal of a message sent too soon.
  Moderators, VIPs and the like get no countdown where the app knows of the role; commands never wait.
- `SentMessages`: 20, in memory, gone at logout.

## All queues and suspicious users
- `ModFeeds` has two parts per channel now: the queues (5 event types) and the rest (mod log, shield mode). The new screen
  follows only the queues, for up to 35 channels: Twitch allows 300 subscriptions per connection and an open chat needs
  about 25.
- AutoMod's held messages and suspicious users can't be listed by the API, so they appear from the moment the screen is open.
  Unban requests are loaded.
- Marking uses `POST`/`DELETE /helix/moderation/suspicious_users` with the scope `moderator:manage:suspicious_users`. It is asked
  for at the next login (`Scopes.suspicion`); without it the app offers *Log in again*. Twitch can't be asked for a user's current
  mark, so the card only shows one it has heard of.

## To check on a phone
- [ ] In an ad break filled from the recording: the note "Chat waits … s for the video" appears, chat stops for about that
      long and goes on in step; after the break it catches up. *Show now* brings everything at once.
- [ ] Playing normally, the note never shows. If it does with a stream that is only a little slow, the usual latency is set
      too low (`ChatDelay`).
- [ ] Slow mode channel: send a message, the button counts down and Twitch accepts the next one at 0.
- [ ] Empty box: the button lists what was sent, newest at the bottom; a tap puts it in the box.
- [ ] Menu › Moderation › All queues with several channels: a held message shows up and Allow/Deny works.
- [ ] User card › Suspicious… › Monitor: first "log in again", afterwards it works, and twitch.tv shows the mark.
