# No black flash when the video moves between the channel screen and the mini player

- Each has its own SurfaceView, black (ContentFrame's shutter) until the player has drawn on it. `VideoStill` copies
  the last picture off the old one (`PixelCopy`), `MiniDock.still` carries it, and `VideoSurface` shows it in the
  shutter until the first frame.
- **Why not one app-wide video surface:** it would have to sit under every screen, with holes in them, and take over
  picture-in-picture, pinch zoom and the clipping. Too much to risk for a flash. The still never touches the player.
- No still (black as before): more than one video on screen, a failed copy, or one that takes over 60 ms. A tap on the
  mini player waits for the copy, so 60 ms at most.
- Not covered: leaving a channel in landscape with back, where the mini player appears by itself afterwards.
- **Untested on a device:** both directions in Fit, Fill and Stretch, paused, and that the still lines up with the video.
