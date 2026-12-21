# Drop progress as a pop-up (2026-12-21)

The drop progress bar left the chat banners; it pops up at the bottom edge of the player for a moment.

- `drops/DropPopups.kt`: `DropSteps` decides when progress is worth showing (5+ minutes since last shown; the first
  sight of a drop only sets the baseline). Finished drops come from `Drops.finished`, sent where the note is made
  (`tell`), for any channel, also one earned by a background lurk.
- `ui/drops/DropPopupBar.kt`: the bar, its timer and the sideways swipe. `PlayerBox` has a `bottomOverlay` slot; the
  controls' bottom row and the notes over the video move up by its height. While lurking with the video folded away it
  shows under the lurk bar. Not in PiP or the mini player (the notification covers a finished drop there).
- With "Keep the progress bar on screen" on, a swipe hides it until the channel earns another drop; steps still pop up.
- "N drops ready to claim" no longer shows on the channel screen: the menu count and the Drops window have it.

Untested on a device.
