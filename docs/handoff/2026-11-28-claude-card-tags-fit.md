# Stream card tags fit the card: the rest in "+N" (StreamCard.CardTags)

- Report: in the two-per-row layout the third tag or the "+N" chip was squeezed into an empty pill, or a tag cut off
  ("lu"), because the old `Row` always laid out 3 tags + "+N" whatever the card's width.
- Decision: `SubcomposeLayout` reads each chip's natural width (intrinsics) and `fitTags` drops tags from the end until
  the shown ones plus "+hidden" fit; still at most `CARD_TAGS` (3). One-per-row cards look as before (everything fits).
- The first tag always stays (ellipsized beside "+N"), so a lone long tag is still tappable; "+N" is capped at the
  card's width. Only if "+N" leaves no room at all does it show alone.
- Rejected: `FlowRow(maxLines = 1)` with an overflow indicator: `FlowRowOverflow` is deprecated in current Compose.
- Untested: not compiled here (no Android SDK); not seen on a phone. Check two-per-row and landscape grids.
