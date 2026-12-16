# Drops farm mode: auto-lurk plays a channel that earns a started campaign

- `drops/DropFarm` (run by `StreakWorker` after `lurkStep`, auto-lurk on, outside quiet hours): one lurk with
  `LurkPurpose.Drops` at a time. Targets: `DropsState.farmTargets` (in progress, active, game known, account linked or
  unknown, a drop still to earn, ending soonest first). Candidates: Helix `GET /streams?game_id=` (30, most viewers),
  "DropsEnabled"-tagged first, minus channels found not earning (2 h) and stopped/failed streams. 3 tries per campaign.
- No allow-list query: the website's `DropCampaignDetails` hash isn't known here. Instead, after `CHECK_AFTER_MS`
  (5 min) the farm reads `DropCurrentSessionContext` for the channel; a channel earning none of the campaign's drops
  is stopped (`BackgroundLurk.stop`, which runs the check again at once) and skipped.
- `LurkPlan.replaces`: Drops replaces Balance; Streak replaces Drops. Drops lurks play `FARM_LURK_MS` (60 min), then the
  check usually starts the same channel again. `Drops` now follows the drops topic while any background lurk plays.
- `WatchStreaks.scheduleWorker` keeps the worker scheduled while farming is on (even with empty lists).
- Untested on a device: whether `DropCurrentSessionContext` answers for a lurked channel, whether Helix tags carry
  "DropsEnabled", and the farm's whole loop with a real campaign. Look for tag `drops` lines starting "Farm:".
- After an app restart the farm doesn't know which campaign a running drops lurk was for: it ends that lurk and picks again.
