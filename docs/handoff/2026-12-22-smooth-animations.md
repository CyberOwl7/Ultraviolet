# Smoother animations, channels that glide all the way out

- **Why closing a channel vanished early:** `MinimizeState.collapse` started its shrink in the same frame as the pop.
  Building the start screen then blocked a few frames, and Compose's clock counts real time, so the shrink came back
  most of the way done (with the Emphasized easing, half the way is gone after a sixth of the time). Found by reading
  the code, not measured on a phone.
- **`Motion.glide` / `SteadyClock`:** an animation whose clock moves at most 34 ms per frame, so late frames hold it up
  instead of skipping it. Used for the shrink into the mini window and the growth out of it.
- **Hand-over:** the channel screen fades itself (`MinimizeState.alpha`) once the shrink is really over. NavMotion's
  exit only keeps it composed for long enough, with 400 ms to spare. The start screen gets ON_RESUME that much later.
- **Stale `dock.handoff`:** it was only reset once no channel screen was left, so a quick reopen or a channel under a
  channel made the next closing pass for a shrink. Also reset when a channel screen stands alone, and on expanding.
- `ChannelMove` (Whole, Split, Mini) replaces `ChannelSplit.active`: in Mini, `CardFrame` adds no corners or shadow of
  its own around the full screen.
- Clips are `Outline.Rounded` with four equal corners (`WindowShape`, `EdgeCard`), which the system clips itself; paths
  are cut out per frame.
- `Motion.exit` no longer uses "emphasized accelerate": on a fade it looked like a blink.
- `Leaving` (ui/common): keeps the last value on screen until its exit is over. Use it for anything shown for a nullable
  value.
- **Not done:** the mini player still makes a new video surface when it takes over (a black moment is possible), and a
  SurfaceView ignores rounded clips and fades. Both need one app-wide video host.
- **Untested on a device:** closing by back, chevron, slow pull and flick, in portrait and landscape; reopening at
  once; closing the mini player in each corner and as the pill; the bars hiding with 3-button navigation and with the
  tabs on top; banners going while chat scrolls.
