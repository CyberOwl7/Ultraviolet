# Smarter emote suggestions

The row over the message box (single stream and multi-view) ranks by habit as well as by name, and offers more than names that
contain the word. Core and app tests ran, and the row was drawn, on a desktop JVM; nothing has run on a device.

- **Ranking** (`EmoteMatch.kt`, `rankEmotes`): one score. `BASE` per match tier, plus `EmoteHabits.score` (at most 30: favorite,
  sent often, sent lately, seen in this chat in the last 10 minutes), plus 40 for the emote picked last for the same letters (20 for
  a shorter start of them). The whole name (115) can only be passed by an earlier pick. Change the balance there, nowhere else.
- **`ChatEmoteWindow`**: in memory, per `ChatEmotes`. The multi-view resolves its messages itself, so it calls `ChatEmotes.seen`.
- **`EmoteUsage`** got `picks` and `followers` (what follows what in sent messages), stored with the rest in `emote_usage`.
- **Without a ":"** a word is often just a word, so initials, typos and meanings then only find emotes the user has used.
- **Typos** show only when nothing else fits. The first letter must be right: that keeps noise and work down.
- **Meanings** (`EmoteMeanings.kt`) is a hand-written list of names known across Twitch. Add to it freely.
- **What to offer** for a text (split names, lone ":", after an emote, closing ":name:") is `offerEmotes` / `closedEmote` in
  `EmoteAutocomplete.kt`, without Android, so all of it is tested (`EmoteOffersTest`).
- **`rememberListFromStart`**: a lazy row holds on to its first item, so better matches coming in before it were out of sight.
  Use it for any row whose best item comes first.
- Speed: about 1 ms a key for 3,000 emotes on the desktop, as before.

## To check on a phone
- [ ] Type "kek", pick KEKWait, send; type "kek" again: KEKWait is first.
- [ ] In a busy chat, type the first letters of what everyone is sending: it is near the front.
- [ ] `:laugh`, `:kapap`, "feels good", a lone `:`.
- [ ] `:kekw:` with the keyboard's own suggestions on: the emote takes its place and typing goes on normally after it.
- [ ] After picking an emote the row stays with it first; tap it twice more.
- [ ] The same in the multi-view's chat box.
