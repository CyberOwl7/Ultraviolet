# Every Twitch event in chat (Dec 23, 2026)

Asked: check every Twitch event again and make sure all can show in chat, power-ups for one.

## What was invisible, and why

| Event | Before | Now |
| --- | --- | --- |
| Celebrations, emote unlocks, custom power-ups | dropped in `LiveChannelEvents`; not subscribed on the own channel | rows (`ChatRedemptionLine.kind`) |
| Community goal contributions | ignored | rows, points added up |
| Polls, predictions, hype trains, raids out | banners only | cards too (`LiveEventCards`), switch in Settings › Chat |
| Chat mode changes, own held message (signed in) | not subscribed | plain lines (`ChatEvent.Info`) |
| Notices from before the channel was opened | only their message | cards by time (`ChatFeed.freshWithNotices`), single stream only |
| `modiversary`, `gifted_drops_summary`, `unknown` | generic card, cryptic if Twitch sent no sentence | own cards, `NoticeKinds.fallbackText` |
| All notices, when creating the subscription failed once | gone until the next reconnect, silently | asked twice more on network or 5xx errors; a refusal is a line in chat |

Also: Hermes calls two power-ups `SEND_ANIMATED_MESSAGE` and `SEND_GIGANTIFIED_EMOTE` (`ChannelPoints.powerUpType` maps
them), its price is often only in `default_bits_cost`; the charity amount's field is `decimal_places`.

## Untested against Twitch

The container reaches neither Hermes nor EventSub. Shapes come from Twitch's reference (EventSub), Chatterino's source
(automatic rewards) and twitch4j (goal contributions; the JSON names are partly a guess). Unknown Hermes messages are named
in Settings › Debug, tag `live`.

- Whether a custom power-up with text also arrives as a chat message isn't documented: `ChatReducer` shows it once either way.
- What Hermes calls a custom power-up's message isn't known: anything ending in `-redeemed` is read as one.

## To check on a phone

1. A channel with power-ups: use or wait for a celebration and a custom power-up; each is one row with the Bits diamond.
2. A gigantified emote: big, on its own line, and the chat row grows with it.
3. A poll and a prediction: one card at the start, one with the result; a prediction also one when it closes.
4. Slow mode on and off while signed in: one line each.
5. Open a busy channel: subs show among the earlier messages, none twice.
6. Settings › Chat › "Polls and hype trains in chat" off: only the banners.

## Left as is

- GIFs in messages show as Twitch's text for them, not as pictures.
- Follows and ad breaks aren't chat events on Twitch either: the stream manager and the player show them.
- Hype train levels in between are in the banner only; multi-view history has no past cards.
