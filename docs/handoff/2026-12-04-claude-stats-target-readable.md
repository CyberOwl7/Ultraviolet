# Stats boxes: subtitles readable with large text, height steady

- At the user's text size "target 3.5 s" showed as "target 3.…" and "Catching up" as "Catching…" (five boxes share
  a phone's width). subtitleLines() (now boxFit(), #147) measures the longest text each box can show (raised target, "heading 1.15×",
  every CatchUpState label, a 10 Mb/s bitrate) against its box width (BoxWithConstraints around the row) and gives
  every subtitle 2 lines (minLines = maxLines) if any doesn't fit, else 1. The row is IntrinsicSize.Min high with
  boxes fillMaxHeight, so they stay even.
- Rejected: plain wrapping (maxLines 2): the row grew and shrank as "Catching up" ↔ "Steady" changed (the user
  spotted it). Shrinking the text: defeats the large UI scale. A shorter label: still cut at larger scales.
- Box widths in subtitleLines mirror the row (BOX_GAP, BOX_PADDING, QUALITY_WEIGHT): keep them in step.
- Untested on a device (not compiled here).
