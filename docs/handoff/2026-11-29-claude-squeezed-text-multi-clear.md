# Squeezed text fixes (points row, multi-view title); hold "Watch N together" to clear

- Points row (ChannelChatUi.PointsRow): now a Column. Line 1: balance, bonus chip, streak (one line, ellipsis,
  takes the rest so the bell stays at the end), bell. Line 2, only with a problem: the problem text (up to 2 lines)
  and "Claim on Twitch's page" (one line, never wraps). Before, everything shared one Row and the unweighted button
  got the leftover sliver (screenshot: "Clai/m/on/Twit/ch's/pag/e").
- Multi-view top bar: the title Text is one line, no wrap; when it overflows (portrait: the segmented layout buttons
  and three icons leave it ~a letter) it's hidden (alpha 0, keeps its weight as the spacer). Landscape shows it.
- Hold to clear: ExtendedFloatingActionButton has no long press, so its interactionSource is watched: a Press held
  past LocalViewConfiguration.longPressTimeoutMillis clears (FollowActionsViewModel.clearMulti -> MultiStreams.clear,
  layout kept), haptic, snackbar "Multi-view cleared · Undo" (restore). The click the release then sends is skipped
  (`held`, reset on every new press). Inside the multi-view, its reset button already clears everything.
- Rejected: Modifier.combinedClickable on the FAB content (padding area would still be the FAB's plain click).
- Untested: not compiled here (no Android SDK); check TalkBack's double-tap-and-hold on the button too.
