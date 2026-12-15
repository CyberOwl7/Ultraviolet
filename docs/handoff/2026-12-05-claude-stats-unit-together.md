# Stats boxes: a number keeps its unit when the second line wraps

- After #140 the user's large text wrapped "target 2.5 s" as "target 2.5 / s". InfoBox subtitles now go through
  keepUnits(): a space after a digit and before a unit ("2.5 s", "9.5 Mb/s"), or before ↑/↓, becomes a no-break
  space. Display only; LiveInfoText's strings (and their tests) are unchanged. subtitleLines() (now boxFit(), #147) still measures the
  plain strings: same width, so the one-or-two-line decision is unaffected.
- Untested on a device (not compiled here).
