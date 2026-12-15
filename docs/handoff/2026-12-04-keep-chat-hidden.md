# Landscape chat hidden is remembered (PlaybackPrefs.chatInLandscape)

- ChannelScreen's "chat beside the video" flag was rememberSaveable in the screen; minimising pops the ChannelRoute
  entry, so reopening (or any new stream) started with chat shown. The user wants every stream to open the way they
  left it: now a saved setting, PlaybackPrefs.chatInLandscape ("chat_in_landscape"), set by the chat button.
- Tried first and dropped: keeping it in ChannelViewModel (survived minimising, but new streams started with chat).
- No Settings switch (the player's chat button is the control). Until the setting loads (the first moments of a
  fresh start) chat shows, like other playback settings' defaults.
- Untested on a device (not compiled here).
