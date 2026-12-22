### Changed

- Smoother screen changes: slides start more gently and are easier to follow, and clipping the moving player and chat
  costs less on every frame.
- Closing the mini player slides it off over the nearer edge of the screen instead of blinking out.
- The start screen's bars slide all the way off the screen when they hide.
- Poll, prediction and hype train bars move to their new values instead of jumping.
- The "Watch together" and "Chat paused" buttons grow in and shrink away instead of popping.

### Fixed

- Closing a channel into the mini player often skipped most of the way or vanished before it got there. It now glides
  the whole way, even when the screen under it takes a moment to load.
- After reopening a channel quickly from the mini player, or minimising one opened from another channel, the next
  closing had no movement at all.
- Minimising with the button or back could jump sideways first if the video had been pulled down and let go before.
- Closing the small lurk or audio-only mini player no longer flashes the big one on its way out.
- Chat banners, the pinned message and the notes over the video fade out whole instead of going blank at once.
