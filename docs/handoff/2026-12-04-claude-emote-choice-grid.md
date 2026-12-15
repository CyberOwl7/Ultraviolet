# Power-up emote pickers fill the dialog

- RewardsSheet's emote and modifier pickers were FlowRows of wrap-content cells, leaving a gap on the right.
  ChoiceGrid (BoxWithConstraints + FlowRow, maxItemsInEachRow) now fits as many cells as possible (emotes ≥ 52 dp,
  modifiers ≥ 88 dp for their names) and shares the leftover width between them; cells are 0.5 dp under the exact
  share, since pixel rounding could otherwise push a row's last cell onto the next line.
- Rejected: Arrangement.SpaceBetween (spreads a short last row out of line with the columns).
- Untested on a device (not compiled here).
