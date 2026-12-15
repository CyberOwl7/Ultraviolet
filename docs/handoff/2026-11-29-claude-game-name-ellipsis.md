# Long game names cut short, stats kept (GameAndStats)

- Report (screenshot, portrait): "Super Mario Party Jamboree  ·  1.3K viewers  ·" with the uptime cut off. The line
  was one Text (game, viewers, uptime joined), so a long game name pushed the end off.
- Fix: GameAndStats, a Row: the stats ("  ·  1.3K viewers  ·  6:31") unwrapped, the game name weighted
  (weight(1f, fill = false)), so it's measured last, gets the leftover width and ends in "…". Used by the portrait
  info (ChannelScreen.StreamInfo, "N viewers") and the landscape overlay (StreamInfoOverlay, count only).
- Untested: not compiled here (no Android SDK).
