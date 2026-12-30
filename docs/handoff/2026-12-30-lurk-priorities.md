# Lurk priority per channel, in percent

Asked for: "expose the lurk priority to users or, ideally, add a place for it where people can set their lurk priorities per channel by a
percentage". Until now only creator support had a priority switch; the auto-lurk list was shared out evenly.

## How it works
- `LurkPlan.order`: the turns are sorted by time lurked in the stream divided by the percentage, then by the higher percentage. With the same
  percentage everywhere (50 is the default) the order is the old one.
- 0% (`LurkPlan.takesTurns`): no turns, only the lurk for the streak. A lurk by turns that is playing ends when its channel is set to 0%
  (`BackgroundLurk.awaitUnpicked`). Raised from 0%, a check runs at once.
- Stored in `watch_streaks` as `lurk_percents` ("id:percent", only what differs from the default); goes when the channel leaves the list, and at
  logout with the list.
- Settings › Watch streak: `ui/settings/LurkPriority.kt` replaces the list's chips with a slider per channel. The same slider is in a dialog in a
  listed channel's menu.

## Choices
- The percentage is a weight of its own, not a part of 100: channels are rarely all live together, and changing one would move all the others.
- Streaks first, whatever the percentage: each needs only 11 minutes, and auto-lurk is there to keep them.
- A higher percentage doesn't cut a running turn short; it counts from the next turn.
- The time counts per stream. A channel that goes live later first catches up to its share.
- Creator support's priority switch still goes ahead of all turns.
- New texts are English only, as usual.

## To check on a device
- [ ] Three or more listed channels live for a few hours with different percentages: the time lurked roughly follows them.
- [ ] Scrolling Settings › Watch streak with many channels on the list doesn't move a slider.
