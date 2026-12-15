# Landscape: the system's top-edge pull isn't a minimise swipe

- In landscape full screen the status bar is hidden; pulling it (and the notifications) down from the top edge also
  reached the player's swipe layer, which minimised. playerSwipes(systemEdge): a press within that strip of the
  window top (localToWindow of the player's coordinates) is left alone. ChannelScreen passes 40 dp in landscape,
  0 in portrait (the status bar sits above the player there). A swipe starting lower minimises as before.
- Untested on a device (not compiled here).
