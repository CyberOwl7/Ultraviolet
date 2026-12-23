# Safer moderation gestures

One swipe could delete a message for good. Now no swipe acts by itself. Checked with simulated finger movements on the real
screens on a desktop JVM; nothing has run on a device or against Twitch.

- **Swipes** (`ChatList.kt`, `SwipeActions`): right replies in every channel, left calls `ChatModHooks.onActions` where the user
  can act on the sender. Both fire at 64 dp.
- **`MessageActions`** (`ui/mod/MessageActions.kt`): the buttons, shared by the sheet a left swipe opens and the top of the
  long-press menu. The sheet doesn't sit in the row, as rows move while chat does. Lengths: `TIMEOUT_PRESETS` (`UserCard.kt`).
- **Menu open = chat waits** (`menuOpen` in `ChatList`): the menu hangs on its row and moved with it. Also for viewers.
- **Undo list**: `ModActions.punished` (rules in core `Punishment.kt`), for every way to time out or ban in the app. In memory only.
  Someone else lifting one takes it off through the mod log (`ModFeeds`); the user's own lifts from another device don't, then
  Undo says they aren't banned and the entry goes.
- **Allow and Deny in chat**: a held message's row carries its ID (`ModEventCards.HELD_MESSAGE`); the buttons show while it is in
  the AutoMod queue. Not in the multi-view's chat, which has no mod tools.

## Decided against
- Deleting with a delay and an Undo: everyone else would keep seeing the message meanwhile.
- A switch that brings the instant swipes back: easy to forget it is on.

## To check on a phone
- [ ] Swipe right replies and swipe left opens the sheet, also with Android's gesture navigation (start a little in from the edge).
- [ ] Delete, each timeout, Custom, Warn and Ban from the sheet and from the long-press menu.
- [ ] Hold a message in a fast chat: the menu stays put, and chat catches up once it closes.
- [ ] Time out two people, undo the first from the mod bar; one lifted by another moderator leaves the list.
- [ ] Allow and Deny on a held message: the buttons go and chat says what was decided.
