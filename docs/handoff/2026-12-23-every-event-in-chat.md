# Every event in chat (Dec 23, 2026)

Asked: follows and ad breaks, left out of chat on purpose so far, should show there too: "absolutely all events". Follows
2026-12-23-twitch-events-in-chat.md, whose "Left as is" no longer holds.

## What was added

| Where it comes from | Rows in chat | Code |
| --- | --- | --- |
| Hermes, any channel | ad breaks, stream up and down, title and category, creator goals, rewards made, changed and removed, community goals, points earned, bonus ready | core `live/ChannelEventCards.kt` |
| Hermes, any channel | pins, raid announced and called off, hype train levels, leader, about to start, ready again | core `live/LiveEventCards.kt` |
| IRC beside EventSub, any channel | who was timed out (how long) or banned | core `chat/NoticeStacks.kt`, `AnonymousChat.extras` |
| 7TV, any channel | emotes added, removed, renamed; another set | `emotes/LiveEmotes.kt` |
| EventSub, chat | Shared Chat: who came and left | `ui/channel/ChatFeed.kt` |
| EventSub, owner and moderators | follows, shoutouts received, the mod log, AutoMod, unban requests, suspicious users, warnings read, Shield Mode | `live/ChannelActivity.kt`, core `moderation/ModEventCards.kt` |
| EventSub, own channel | subs at once, subs ended, redemptions done or refunded, charity campaigns | core `stream/ChannelChanges.kt` |

- `NoticeCategory.group` says which switch in Settings › Chat a row belongs to, `isQuiet` that it is a small row.
- One `ChannelEventCards` per open chat gets both Hermes' and EventSub's events, so what both tell is shown once.
- Where the user moderates, the mod log's line (with who did it) replaces the one made from IRC.
- A sub on the own channel is shown at once and gives way to chat's own notice when the viewer shares it
  (`ChatReducer.oneSub`).
- `ChannelActivity` has an EventSub subscription of its own: a refused type there never holds up the chat's "Connected".
- Three more scopes, asked for but not required (`Scopes.chatEvents`): logins from before miss received shoutouts, charity
  campaigns and AutoMod setting changes until the next login, without a banner about it.

## Left out

- Whispers: private, they have their own inbox and would show on a shared screen.
- What only counts up: viewer numbers, every single vote, every step of a goal.
- Guest Star / Stream Together: its scopes are in beta, and a scope Twitch refuses would break logging in.
- `tos-strike` and `watchparty-vod` on the playback topic: what they mean isn't documented.

## Untested against Twitch

The container reaches neither Hermes, EventSub nor 7TV, and nothing ran on a phone. The EventSub payloads are those of
Twitch's reference. `broadcast-settings-update`, `creator-goals-events-v1`, the hype train extras and the reward and
community goal messages are read as open-source clients log them. A topic Twitch refuses shows nothing and leaves a line in
Settings › Debug, tag `live`.

## To check on a phone

1. Own channel, signed in: change the title and the category (one row each, not two), run an ad, start and end the stream.
2. A follow on the own channel: a row at once; several close together share one row.
3. In a channel you moderate, time someone out: one row with who did it. In one you don't: one with who and how long.
4. A message AutoMod holds: a row with its text, then one with the decision.
5. Pin and unpin a message: a card each.
6. Any channel with the twitch.tv login: about every 5 minutes "You earned 10 channel points for watching".
7. Settings › Chat: each of the new switches off, and its rows no longer come.
8. A busy channel with many timeouts: rows join, and chat stays smooth.
