### Fixed
- Chat no longer drops to read-only IRC for the rest of a visit when the network changed (Wi-Fi to mobile data, a
  short dropout) at the moment chat was subscribing: the next connection subscribes again, so Shared Chat events and
  your own channel's polls, predictions and redemptions keep coming.
- With "Event cards" off in Settings › Chat, a sub or resub with a message that was already shown among the earlier
  messages could crash the app after chat reconnected. It's now shown once.
- "Blocked terms & bans" on your own channel: tapping "Load more" twice in the banned list could crash the app.
- An emote tapped in a video's chat replay no longer opens its info sheet later, on the next channel you open.
- A link in chat without `https://` in front that has another address inside it
  (`web.archive.org/web/2020/https://…`) now opens.
- After switching accounts, the moderator tools of a channel the new account moderates could be missing for a few
  minutes when the account before moderated no channel.
- Favorite and recently used emotes keep being saved after one failed write (a full disk), instead of not at all
  until the app restarts.
- Watch streaks: a stream you watch in the app is noted as watched even when the check ten minutes in fails (a
  short dropout): it is asked again each minute. Before, such a stream could later be reminded about or lurked
  although you had watched it.
- Channel points: the bonus is claimed once when it is announced twice, instead of leaving "claim failed" under the
  chat; the notes about points that couldn't be read or claimed go away once it works again.

### Developer
- The debug log no longer carries a channel name or an error's message from the chat log service, `/me`, Chat
  Identity, chat replay and the watch streak count lines.
- `ChatNetworkWatcher.acquire` / `release` are synchronized: a chat ending on one thread while another started on a
  different one could unregister the new network callback and leave the old one registered.
- `EventSubClient.createAll` skips entries whose session is gone or which aren't wanted any more, before the request
  and when it fails.
