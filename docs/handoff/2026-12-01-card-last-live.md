# User cards: "Last live" line (ViewerGql.lastLive)

- User's request: under the follow info in user cards, when the person was last live.
- Source: anonymous GQL `user(id) { stream { id } lastBroadcast { startedAt } }` (the website's "Last live" on an
  offline channel page; field confirmed in another open-source client's schema and query, namecallfilter/flow).
  The app's own LiveSeen only knows followed channels it saw live, so it isn't used here.
- Shown on both cards (viewer card in ChannelChatUi, mod card UserCard; ChannelModViewModel now injects ViewerGql):
  "Live now", or "Last live <date> (<age> ago)" with the date in Settings › Date format (AppDateTime.date, new:
  date with year). No line while loading, on an error, or with no lastBroadcast (never streamed, or Twitch didn't
  say: not shown as "never").
- Untested: not compiled here (no Android SDK); whether anonymous answers include lastBroadcast for everyone.
