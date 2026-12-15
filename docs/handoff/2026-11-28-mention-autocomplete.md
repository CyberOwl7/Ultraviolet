# @ mention suggestions in the chat box (ChatterList, MentionAutocomplete.kt)

- Source: everyone whose message the chat showed (ChatFeed's new messages each flush) plus the earlier messages put
  above it (phone log / chat logger, often back to the stream start), and the channel's own login. Kept in
  ChannelViewModel's ChatterList (login -> display name, last message time; up to 3,000, least recent fifth dropped
  past that, never the channel), separate from the chat lines, which are trimmed to 500.
- Matching: login or display name starts with what follows "@" (any case), latest to chat first, up to 20; a bare "@"
  lists the latest chatters; a fully typed name closes the row. The user themselves is left out.
- The row is worked out when the typed text changes, not as chat moves (a bare "@" misses newer chatters): live
  updates would move the chips under the finger.
- Inserted text: "@DisplayName" when it's the login in other case, else "@login" (localized names aren't mentions).
- Rejected: Twitch's chatters list (Helix Get Chatters) is moderator-only; could be added for channels the user moderates.
- Not done: multi-view's chat box (MultiChatPanel) has no @ suggestions.
- Untested: not compiled here (no Android SDK); MentionAutocompleteTest added, not run.
