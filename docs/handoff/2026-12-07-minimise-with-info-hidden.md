# Swipe down on the player minimises, info hidden or not

- InfoSwipe.target: down on the player is Minimize whenever canMinimize (it used to show hidden or partly shown info
  first, so minimising took two swipes; the user found it a trap). Hidden info returns via its peek (the title or
  "stats" line under the player: tap, or drag down, CollapsibleStreamInfo is draggable). Down still shows the info
  where minimising isn't possible (no video yet). Test updated (InfoSwipeTest).
- Untested on a device (not compiled here).
