# Unsent chat text kept across PiP and minimizing, for the playing stream only (NowPlaying.chatDraft)

- Report: write a message, go to PiP (or minimize) to check something, come back: the text was gone. ChatInput's
  rememberSaveable only survives configuration changes; the box leaves composition in PiP, and minimizing ends the
  channel screen (and its ChannelViewModel), so the state went with it.
- Fix: the draft (text + cursor) lives in NowPlaying, the singleton shared by the channel screen, mini player and
  service, via ChannelViewModel.chatDraft; ChatInput starts from it and writes it after each recomposition
  (SideEffect). Kept only for the playing channel (user's rule: "only while watching, in PiP or minimized"):
  set for another channel is ignored, started() with another channel and cleared() (left the stream, closed the mini
  player) drop it; a sent or emptied box drops it too. Nothing kept for an offline channel (no stream playing).
- Rejected: a per-channel in-memory map (first version in this PR): kept drafts after the stream was left.
- Not done: multi-view's chat box (MultiChatPanel).
- Untested: not compiled here (no Android SDK).
