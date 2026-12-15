# Presence page no longer seen through the channel screen's chat (opaque NavHost)

- Report (screenshot): while a stream plays, the presence page (PresenceLayer's hidden tile, centred, zIndex -1
  behind the NavHost) showed through the chat, whose background is see-through; hiding latency stats or folding the
  stream info didn't help, since the tile is behind the whole screen, not under those.
- Fix: the NavHost gets an opaque background in the AppNav Surface's colour (colorScheme.surface), so nothing behind
  it shows on any screen; looks the same as before otherwise (same colour the Surface painted there).
- Kept: the tile stays laid out and drawn behind the app (Android pauses web views that are gone/invisible); covered
  is fine, as it always was under the home screens. Rejected: alpha 0 or a 1px tile (risks the page being throttled).
- Untested: not compiled here (no Android SDK); check presence keeps "Playing" (panel via ⋮) with the chat covering it,
  and that screen transitions / mini player look unchanged.
