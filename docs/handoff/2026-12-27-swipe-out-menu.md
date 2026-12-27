# The main menu over the stream, wide and narrow screens

The start screen beside a channel (from 840 dp, `AppNav`) is gone; it is a panel over the channel on every size now. Tried in Robolectric with
the whole app against a pretend Twitch, with simulated fingers, at 320, 412, 673, 800, 915 and 1280 dp. Nothing ran on a device.

## How it works
- **`ui/home/HomeDrawer.kt`:** `HomeDrawerState` (in `AppNav`, reached through `LocalHomeDrawer`), the panel, and `homeDrawerSwipe` on the
  video. The panel is outside the `NavHost`, so it closes smoothly while another channel opens under it. It uses the start screen's own
  view models, and its page and scroll position are kept while it is away. It is only composed while it shows.
- **Who gets a swipe to the right on the video:** with chat beside it, the left 40 % is the menu's and the rest hides chat (`chatSwipe`).
  Otherwise it is all the menu's. It is off with Settings › Player › Swipes on the video; the button stays.
- **The screen's side** is Android's Back. In landscape the middle 200 dp of the left side is the menu's (`systemGestureExclusion`).
- **Closing:** Back, a tap or swipe beside it, or its right edge. Swipes on its pages change the pages, as on the start screen.
- **Menu button:** only where the player's top row is 440 dp or wider, and not in focus.
- **`ui/common/ReadingList.kt`:** a `LazyColumn` at most 720 dp wide in the middle. Use it for new pages made of rows. `FullScreenDialog` has
  the same width.
- Multi-view under 360 dp: smaller layout buttons and no title.

## Choices
- No setting to bring the fixed column back.
- Channel pages, catch up and the stream grids still use the whole width.
- New texts are English only, as usual; the other languages' text for "Swipes on the video" doesn't mention the menu yet.

## To check on a device
- [ ] Tablet on its side: pull the menu out from the left part of the video, and from the screen's left side at half height.
- [ ] The same place higher or lower on the side is still Back.
- [ ] The first pull is smooth while a stream plays (the start screen is built then).
- [ ] Phone upright and on its side; picking a channel, Settings inside the menu, turning the device with it open.
- [ ] Light theme on a phone: the status bar's clock is readable over the open menu.
- [ ] Zoomed-in video: a swipe pans the picture, not the menu.
