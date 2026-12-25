# Emote suggestions per channel, and numbers

Builds on `2026-12-23-smarter-emote-suggestions.md`; where the two differ, this one holds. All core tests and the tests of the
suggestions ran on a desktop JVM; nothing has run on a device.

- **Use is kept by name and with a time** (`EmoteUsage.sent`, `EmoteUse`): the same emote has another ID in another channel's set.
  A use counts half after 30 days. `counts` and `recent` stay as they were, by key, for the picker's groups; an emote that only has
  those (from before) still scores by them until it is sent again.
- **Per channel** (`EmoteUsage.rooms`): what the user sent and picked in the last 40 channels they wrote in, 50 emotes each. Under 100 KB
  when full.
- **What a chat uses over time** comes from the counts the emote download already kept (`EmoteUsageStore.often`), by image address;
  `ChatEmotes.keyOfImage` turns those into emotes. `ChatEmotes.seen` counts, so the multi-view's chats count now too.
- **Weights** are in `EmoteHabits.score`: this channel 8 per doubling, anywhere 4, freshness up to 8, favorite 10, chat now 3.5 per
  doubling, chat over time up to 8, usual follower 8, channel's own 1.5. All of it together still adds at most 30.
- **`picks` and `followers`** hold names now, not keys. Entries written by 1.8.44 to 1.9.1 hold keys: picks still work, followers are ignored
  and age out.
- **Numbers** are a match tier of their own (`EmoteMatch.NUMBERS`), between a word inside the name and anywhere in it; it works without
  ":" too. Spelled-out numbers go through `EmoteMatch.spellings`, zero to ten.
- **A digit alone** without ":" only finds names that start with it: chats vote with numbers.
- **People** (`suggestMentions`) use the same matching, only after "@".
- Speed: 1 to 4 ms a key for 3,000 emotes with full histories on the desktop.

## To check on a phone
- [ ] Send one emote a few times in one channel and another in a second one; type their common first letters in both.
- [ ] In a channel you often watch but never wrote in: a lone ":" starts with what its chat uses.
- [ ] "4", "4 head", "five head", "head4" where 4Head and 5Head are (Twitch has 4Head, 7TV often 5Head).
- [ ] A chat voting with "1" and "2": the row stays out of the way.
- [ ] After updating, favorites, Recently used and Most used are as before.
