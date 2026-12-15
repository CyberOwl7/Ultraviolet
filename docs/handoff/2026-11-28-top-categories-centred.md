# Browse › Top categories grid spread across the width (BrowsePage.CategoryGrid)

- Report (screenshot, portrait): three tiles per row with all the spare width on the right; landscape looked fine
  (more columns, so less left over).
- Decision (user's pick): keep the 96 dp tiles; as many columns as fit with 10 dp gaps, then the spare width goes
  into the gaps, so the first column lines up with the "Top categories" title and the last with the right edge. Rows
  stay 10 dp apart; the last, partial row uses the same columns. Worked out in pixels as the FlowRow rounds them
  (`maxItemsInEachRow` = columns), so the count always fits; a pixel or two may be left at the right.
- Rejected: centring the block (first try in this PR: left a margin on both sides, out of line with the title);
  stretching tiles to fill (bigger, softer box art; changes landscape, which was fine).
- Untested: not compiled here (no Android SDK). Gaps can reach ~60 dp on widths where a column only just misses
  fitting; check portrait and landscape.
