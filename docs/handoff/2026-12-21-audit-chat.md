# Audit of chat, emotes, moderation and whispers

Read: the chat sources (EventSub client and repository, anonymous IRC, gap fill, recent-messages, the log archive),
the reducer, feed, list and text builders, chat input and autocomplete, the phone's chat log and history, emotes
(repository, 7TV/BTTV/FFZ sockets, room emotes, picker, usage, GIF previews), moderation (commands, actions, feeds,
history, roles, the mod bar, cards, lists and queues), whispers, the multi-view chat, chat replay and chat links.
`ui/settings/ChatDisplaySection.kt` was only skimmed (rows of switches).

## Fixed here
- `EventSubClient.createAll`: a create that failed after its session was gone (the socket and the request dropped
  together on a network change) was reported as `Failed`. `ChatRepository` turns that into `CANT_READ`, and
  `ChatSource.signedIn` then reads the chat over anonymous IRC until the screen closes, although the next session
  would have subscribed again. Now an entry is only marked failed while its session is still the live one and the
  entry still wanted; such entries are also skipped before the request (no create-then-delete for a dead session).
- `ChatReducer.addNotice`, event cards off: the notice's message is only added when its ID isn't shown yet.
  `ChatHistory.merge` lists a notice's message as a plain message, so a gap-fill `Backfill` with the same notice
  added a second `ChatLine.Message` with the same key ("Key was already used" in the LazyColumn). Test added.
- `ModListsViewModel.loadBanned`: pages are merged by user ID (the list is keyed by it; two taps on "Load more"
  appended the same page twice).
- `EmoteTaps.tap` only counts while an `EmoteInfoHost` is on screen (`hostShown`). `VideoPlayerScreen`'s chat replay
  uses `ChatList` without a host, so a tap there stayed in the global state and opened the sheet on the next
  channel screen.
- `ChatLinks.find`: `https://` is added unless the link starts with a scheme ("://" anywhere counted before). Test
  added.
- `ModRoles`: the "empty list fetched at" time is kept with its account.
- `EmoteUsageStore`: a failed DataStore write no longer ends the writer loops.
- `ChatNetworkWatcher.acquire` / `release`: `@Synchronized`.
- Debug log: no channel name or exception message in `ChatHistory.earlier`, `MeCommand.send`,
  `ChatIdentityViewModel.load`, `ChatReplayController` and `ChannelChatViewModel.refreshStreak`.
- `ChannelChatViewModel` (found by the drops, points and streaks check): the read that records a stream as
  watched (`WATCHED_AFTER_MS` in) is tried up to `WATCHED_READ_TRIES` times a minute apart instead of once;
  `claimIfAllowed` claims one bonus ID at a time (`claiming`; its points event and a points read both brought it,
  and the second claim's refusal left `points_claim_failed`); `pointsProblem` is cleared when the points are read
  or the bonus is claimed again.

## Left as is (uncertain, needs a device, or changes behaviour)
- `ChatReducer.backfill` and `ChatHistory.merge` apply a `UserCleared` from recent-messages to every message of
  that user, also to ones sent after the timeout ended. Needs the clear's time on `ChatEvent.UserCleared`
  (`tmi-sent-ts`) and a "sent before it" check in both places.
- A backfilled notice whose message history already shows still gets its card at the end (event cards on): the
  message is then there twice, once plain and once in the card.
- `EventSubClient`: a subscription registered while a `session_reconnect` handover is under way is created on the
  old session and then deleted (the session ID no longer matches), and the new session doesn't create it
  (`fresh` is false): that chat stays silent until the next reconnect. A create answered with 409 never learns the
  subscription's ID (no `Subscribed`, nothing to delete on leaving). A create that fails with a network error on a
  live session still means IRC for that chat (no retry).
- `ChatSearchViewModel.MAX_SEARCHED` is 3,000 (its comment says the log keeps that many); the log keeps 10,000 a
  channel now, so search covers the newest 3,000.
- `MultiChatViewModel.send` doesn't go through `ChatCommandRouter`: a moderator command typed there is sent as a
  message. Check what Twitch does with it.
- `ChannelModViewModel` reads chat through `ChatRepository` directly, so a moderator's EventSub chat subscription
  stays while the screen exists, also after the background chat setting let the chat itself go; its spike ticker
  runs once a second for as long as the view model lives.
- `ChannelModViewModel.lockdown` takes default chat modes as "before" when the modes never loaded; lifting it then
  turns everything off.
- `ModFeeds` keeps each channel's feed (mod log, AutoMod queue, problems) in memory for the process, across an
  account switch.
- `Whispers`: `whispers.json` of a logged-out account stays on the phone until another account's whispers are
  saved; the open window isn't closed on an account switch.
- Debug log lines that carry a "reason" which is Twitch's answer most of the time but an exception's message when
  the request itself failed: `ChatSource` (refused / disconnected / problem), `Whispers.status`,
  `ChatIdentityViewModel.change`, the power-up and cheer lines in `ChannelChatViewModel`. Needs the core results to
  say which it is.
- Memory that only grows: `EmoteRepository.cache` and `locks` (every channel visited or pre-cached),
  `EmotePrefetcher.fetched`, `GifPreviews.tenor`, `ChannelModViewModel.checkedFirstTime`.
- Main-thread work per keystroke or per batch: emote suggestions and the picker's search rank every usable emote;
  `ModCardHistoryText` scans all chat lines per history row whenever a line is added; `chatPronounsOf` collects a
  flow per row.
- `ChannelChatViewModel.start` and `ChannelModViewModel.start` give up when the channel lookup fails (no retry):
  badges, Shared Chat, points and mod tools stay away until the screen is opened again.
- `docs/HANDOFF.md` still says the chat log keeps 3,000 a channel and 60,000 in all (10,000 and 150,000 now).
