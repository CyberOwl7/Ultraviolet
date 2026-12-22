### Fixed

- Watch streaks: a background lurk that breaks off before the stream counted no longer uses up that stream's reminder;
  the stream is lurked again, or you are reminded.
- Watch streaks: a stream counts as watched after 10 minutes of it playing. Paused time no longer counts, and streams
  watched in the multi-view or the mini player now do.
- Auto-lurk leaves room for the multi-view: its streams take Twitch's two credited places like the player's, and a channel
  open in a tile isn't lurked as well.
- Auto-lurk no longer cuts a lurk short for a streak without a place for it, and a stream closed by swiping the app away
  no longer holds a place.
- Turning auto-lurk off in Settings ends the lurks that are playing.
- Watch streak bonuses, points and drop progress are no longer missed for a whole stream after a short network outage at
  its start.
- Multi-view: moderator commands such as `/ban` are carried out instead of being sent to chat as a message.
- Messages removed by a timeout, a ban or a chat clear stay marked as deleted in the chat history kept on the phone.
- A reward Twitch once called out of stock can be redeemed again in the same stream when it is back.
- Drops: a failed automatic claim is tried again, and drops earned while auto-claim was off are claimed once it is on.
  A short network outage no longer stops a drops lurk that works.
- A deleted whisper conversation stays deleted; only whispers written afterwards bring it back.
- 7TV, BTTV and FFZ emotes that couldn't be loaded are tried again after 2 minutes instead of 30.
