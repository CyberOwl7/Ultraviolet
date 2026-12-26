# Folding the event bars, quieter chat, focus

One swipe folds the stream info and then the event bars; more switches for what the app writes into chat; a focus toggle in the player.
The swipes were simulated on the real screen parts in Robolectric. Nothing ran on a phone.

## How it works
- **Two steps** (`ui/channel/StreamInfoSwipes.kt`): `FoldState` is one part, `FoldDrag` one finger moving the part at hand and then the
  other, `foldTwoSteps` the sums. Between them the finger goes 24 dp without moving anything, so the first step is easy to stop at.
  A flick only takes the part the finger is on. In wide windows the info and the chat are side by side: each folds by itself.
- **What folds with the event bars** (`bars` in `ChatBanners`): Shared Chat, the event strip, polls, predictions, hype trains, the pinned
  message. Raids, the connection, resubs to share and the points bar stay. Banners too tall for their room scroll instead
  of folding under the finger; the video and the stream info still fold them.
- **Folded**, they leave a thin strip, or none under the folded stream info, whose own strip is then there for both.
- **`settings/PanelFolds.kt`:** how the parts start, and how they were left (kept over restarts). Turning the phone or coming back
  to the same channel changes nothing.
- **Chat notes** (`ChatFeed.show`): problems and what became of the user's own message always show. With subs and raids off, the
  message written with one is an ordinary message; announcements stay.
- **"Only when there's a change"** also covers how the stream plays (`notesToTell`): not on opening, but when it differs later.
- **Focus** is a playback setting, so it stays on for the next channel. For chat it is `ChatDisplayPrefs.focused()`.
  Moderators keep their bar and pinned message. Lines already in chat stay when it is switched on.

## Choices
- "Default visibility of each" was read as: the two steps can each start shown, folded or as left, and every kind of bar has a switch.
- Focus keeps the points bar and leaves Android's notifications alone.
- The multi-view goes by the new switches but has no folding and no focus.
- New texts are English only, as usual.

## To check on a phone
- [ ] Swipe up on the video: a short swipe takes the info, a long one the event bars too. The first step is easy to hit.
- [ ] Swipe up on an event bar; turning its pages sideways and × still work.
- [ ] A tall poll scrolls in landscape.
- [ ] Gear › Focus on and off, in portrait and landscape. Lurk, stream switcher and support mode come back.
- [ ] Opening a channel writes nothing into chat; flight mode on and off does.
