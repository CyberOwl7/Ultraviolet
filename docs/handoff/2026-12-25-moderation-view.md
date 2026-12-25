# Moderation view and questions before risky actions

Everything that moderates asks first, and a channel's moderators see what Twitch lets an app see: mod log, deleted messages, chat log, answered
unban requests, Twitch's own user logs. Not run on a phone or with a real login.

## Questions first
- `ui/mod/ModQuestions.kt` has every question. A new action that acts on people, messages or the channel gets one there; `ChannelModViewModel`
  keeps the raw actions private and offers `ask…` functions, which put a `ModAsk` into `asked` (drawn by `ChannelModDialogs`, above sheets).
  Public functions without a question come from a dialog that is one already (a reason or a length to choose).
- Chat commands: `ChatCommandRouter.run` gets a `confirm` function and returns null when it was called off; the text stays in the box then.
  `CommandQuestions` holds the question of the chat box.
- Left without a question on purpose: the snackbar's Undo, announcements, `/unraid`. AutoMod's Allow and Deny take two taps on the
  same button instead of a dialog (`HeldButtons`): a double tap counts as one, and it goes back after 3 s.
- The stream manager was not changed. There, *Start streaming* in OBS and refunding a redemption still work with one tap.

## What is kept, and where from
- `ModFeeds` hands every event to `ModHistory.recordEvent`, so the log fills wherever a channel is listened to (chat, its page, All queues for the
  queues). `ModLog` (core) says what is an entry; its ID is made from the event, so repeats and two listeners change nothing. A suspicious user is noted
  once per thing Twitch says about them, not per message.
- Stored as the event's JSON (`@SerialName` on each `ModEvent`): don't rename those, or old entries disappear from the log.
- `RemovedMessage.join` finds who removed a message: the deletion itself, else the first ban, timeout or clear within 6 hours after it.
  Deletions of messages the phone never saw come from the log, since Twitch sends the text.
- moderation.db 1 to 2 is a Room auto migration. Tried in the container on a version 1 file with a note, a message and a channel: all were still there.

## Twitch's user logs
- `ModUserLogs` asks `viewerCardModLogs(channelID, targetID)` on the website's API with the twitch.tv login. Every field was checked against
  Twitch signed out (it answers "unauthenticated", and names fields it doesn't know), but **an answer with data was never seen**.
  If it fails, the card says so and shows the phone's messages. The Twitch check tries it on the user's own channel about themselves; Twitch may refuse
  just that, so also open a card before believing a failure there.
- The mod actions in it are Twitch's own English sentences.
- Twitch has no list of older AutoMod holds, mod actions of a whole channel or suspicious users for apps.

## Double lines in chat
Changing a chat mode now gives two lines for moderators: "Chat is now: …" and who did it. `ModEventCards.TOLD_ELSEWHERE` is where to
leave the second out again.

## To check on a phone
- [ ] Mod bar: Shield, Subs, Emotes, Unique, Slow, Followers, Clear chat each ask, Cancel changes nothing, and the button does what it says.
- [ ] `/shield`, `/slow 10`, `/timeout name 60` in the chat box ask; after Cancel the command is still in the box.
- [ ] Swipe left, *10m*: a question with a room for a reason; Undo in the snackbar works at once.
- [ ] A held message in chat: Allow turns into *Tap again*, and allows with the second tap.
- [ ] Menu › Moderation › a channel: all six tabs; chat arrives in *Chat log* while the page is open, the search finds words and names.
- [ ] Delete a message, time someone out, block a word (also from twitch.tv with another moderator): *Mod log* and *Deleted messages* show it with
      the right name, and still do after the app was closed.
- [ ] Unban requests › Approved and Denied show older ones.
- [ ] A user card with the twitch.tv login: *Messages and actions here, from Twitch* fills, *Load more* goes on. The same without that login.
- [ ] The private notes from before the update are still on the cards.
- [ ] A monitored user writes: the red line is over their message.
