# Smoother transitions

A second pass over motion and wasted work, with the code merged since the faster-app pass (chat events, GIFs, Shouts, chat
after the mini player) as its main part. Core and app tests ran and the changed screens were drawn on a desktop JVM;
nothing has run on a device.

- **`HidingBar`** (home): stays composed and is moved while placing; away, it isn't placed. `AnimatedVisibility` threw the header
  and tab bar away and composed them anew at each change of scroll direction. Whole-frame times on the desktop didn't differ
  measurably (drawing outweighs it there), so what it brings has to be seen on a phone.
- **`foldedAway`** (channel): animated, measured whole, clipped. New things above the chat that go while typing belong in it.
- **`InputExtra`** (`ChatInput.kt`): any row that comes and goes over a message box. A tap on a row that is folding away is
  ignored, since the word it was for has changed.
- **`PlayerBox`**: overlays go through `AnimatedVisibility` / `Leaving`; one spinner for loading and buffering.
- **Multi-view**: `MultiChatSplit` and `MultiLayoutBox` are one `Layout` each, and `tileRects` (tested) says where the tiles
  go. Don't go back to a `Row` / `Column` per arrangement: a tile that changes its place in the composition loses its
  surface, which is black until the next frame arrives.
- **`ChatSource`**: nothing in the flow all chat goes through may wait. Whether the mod log is told is decided when
  `ChannelActivity.chatEvents` starts, and it says so with `onModLog`. (Someone made a moderator while the chat is open gets the mod
  log at the next opening; until then timeouts keep their name and length.)
- **`ModRoles`**: callers waiting for a refresh take the list the first one fetched.
- **`IrcChatMapper.unflaggedRoom`**: with an account, IRC is read only for flags and timeouts; other lines are passed over unparsed.

## Looked at and left
- While tiles glide in the multi-view they can cross; two video surfaces over each other are drawn in an order Android picks.
  If that looks bad on a phone, let `MultiLayoutBox` start with `moved` at 1: the tiles then jump, still without going black.
- The login screen and the app itself still change places in one cut: `MainNav` closes the stream when it leaves, so fading it
  out would keep the stream going meanwhile.
- `Shouts` keeps one topic open while the app is; needed to hear of a first Shout.

## To check on a phone
- [ ] Home: scroll up and down quickly; the bars follow without a hitch. Taps where a hidden bar was reach the list.
- [ ] A stream with polls or a pin on top: open and close the keyboard. The info folds with it, the chat doesn't jump.
- [ ] Type a few words with emote suggestions on, and an "@name"; tap one while it shows.
- [ ] Reply to a message and cancel it, in a stream's chat and in the multi-view's.
- [ ] Open a stream: one spinner until the picture. An ad break with the controls going and coming; picture-in-picture in one.
- [ ] Multi-view with four streams: open and close the chat, all three layouts, "Make main", both orientations. No black flash.
- [ ] A channel you moderate: a timeout shows once, in the mod log's words. One you don't: with its length.
- [ ] Cold start: no spinner before Following.
