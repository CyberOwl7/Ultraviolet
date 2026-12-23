# Useful gestures

Gestures added across the app, each where nothing else used that movement. Finger movements were simulated on the real screens
on a desktop JVM; nothing has run on a device.

- **Swipe right to reply** (`ChatList.kt`, `SwipeActions`): only without mod hooks. A moderator's swipe never replies, not even on
  messages they can't act on, since the same swipe would delete the next message.
- **Pinch chat text** (`TextPinch.kt`): steps of 5 %, saved when the fingers lift. `ChatDecor.onTextScale` null means no pinching.
  `Modifier.onPinch` (`PinchGrid.kt`) is shared with the grids. A size between Settings' steps gets its own chip there.
- **Mini player** (`MiniDock.dragX`, `over`, `closes`): closes when 35 % of it is past the side edge, or on a flick outwards that
  started at that edge. A throw across the screen only moves it. Only left and right: below it are the tab bar and Android's Home swipe.
- **`SwipeAway`** (`ui/common`): was private to the drop pop-up, now also around `BannerFrame` and the moderator's pinned message.
- **`chatSwipe`** (`SidewaysSwipe.kt`): fires once at 56 dp and doesn't follow the finger, as resizing the video every frame is too
  much work. It ignores touches within 32 dp of the screen's sides (Android's Back).
- **`ToTop`** (`ui/common`): the tabs send, `ToTopEffect(section, list)` in a page listens. A new start-screen list needs that one line.
- **Hold for 2×** (`VideoHud.kt`): past videos and clips only. Nothing happens when the picked speed is already 2×.

## Looked at and left
- Volume and brightness by sliding up and down on the video: those swipes already minimize and fold the stream info.
- Swiping between live channels on the video: too easy to lose a stream by accident.
- Swipes on stream cards: sideways swipes on the start screen change pages and lists.
- Double tap on a chat message: every single tap (names, badges, links) would have to wait for a second one.

## To check on a phone
- [ ] Swipe a message right: the arrow colours and ticks when far enough. Scrolling a fast chat never starts a reply by accident.
- [ ] With Android's gesture navigation, a swipe that starts a little in from the left edge replies instead of going back.
- [ ] Pinch a busy chat: no stutter, and the newest line stays in sight.
- [ ] Mini player: move it between corners quickly without closing it; push it out to the left and right; the small lurk pill too.
- [ ] Landscape: swipe the chat in and out, also with the picture zoomed in (then one finger pans) and on the volume slider.
- [ ] Hold a past video, then turn the phone while holding: the speed goes back to the one picked.
