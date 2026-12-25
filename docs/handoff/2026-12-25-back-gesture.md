# The back gesture moves pages like the back arrow

- `NavHost` has transitions of their own for the back gesture (`predictivePopEnterTransition`, `predictivePopExitTransition`). They don't
  fall back on `popEnterTransition` / `popExitTransition`: left out, the library shrinks the page to 70% in place, where it vanishes. AppNav now
  passes `NavMotion.gestureEnter` / `gestureExit`, the same movement as the arrow. A new `NavHost` needs them too.
- Pages that handle back themselves (a stream with the mini player on, a page within Settings) never used the library's.
- `Motion.Follow`: the gesture's progress is the animation's time, so the arrow's easing would lag behind the finger and then overtake it.
  `CardMove` gives the slide and `CardFrame` (corners, shadow, veil) the same easing.
- Checked with simulated gestures on Robolectric (let go, cancelled, from both edges; an ordinary page and a channel), not on a phone.

## To check on a phone (Android 14 or later, gesture navigation)
- [ ] Catch up, Settings, a category, a channel page: swipe back slowly, quickly, and halfway and back again.
- [ ] From the right edge the page also leaves to the right.
- [ ] A channel that is offline: player and chat part with the finger.
