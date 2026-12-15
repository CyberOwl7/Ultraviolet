# Emote info sheet on short screens (EmoteInfoSheet)

- Report (screenshots, phone landscape): the sheet opened half-way, showing only the 112 dp image and the name cut
  off; the details (provider, added by, made by, usable here) needed a swipe up.
- Fix: below 480 dp of screen height (LocalConfiguration.screenHeightDp: phones in landscape, short split-screen
  windows) the sheet skips the half-open state (rememberModalBottomSheetState(skipPartiallyExpanded = true)). If the
  screen is also at least 600 dp wide, the emote sits on the left with the details and buttons start-aligned on the
  right. Content scrolls (verticalScroll) in both layouts so the buttons stay reachable. Taller screens (portrait,
  tablets) are unchanged. Rotating to landscape with the sheet half-open expands it (LaunchedEffect(short)): the
  activity handles rotation itself, so the remembered sheet state keeps its half-open stop.
- Decisions (user's calls): emote stays 112 dp (max 280 dp wide) in both layouts, no smaller. Side by side was tried,
  swapped for "same layout, just fully open", then chosen again as better suited to landscape.
- Short but narrow windows (split screen, under 600 dp wide) keep the stacked layout: a wide emote (up to 280 dp)
  would leave the details too little room beside it.
- Untested: not compiled here (no Android SDK).
