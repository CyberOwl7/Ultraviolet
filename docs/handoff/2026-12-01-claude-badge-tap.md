# Chat badge taps: hit-test each badge's box (ChatList.badgeAt)

- Report: tapping a badge (even with an S Pen, right on it) often opened the user card instead of the badge info.
- Cause: the tap used TextLayoutResult.getOffsetForPosition, the nearest caret position. On a badge's right half
  that's the badge's end offset, the space after it, outside its BADGE_TAG annotation (a zero-length query at a
  range's end doesn't match) and before the name's end, so the user card opened. Roughly half of every badge.
- Fix: badgeAt checks every BADGE_TAG range's own box (its line's top/bottom, horizontal positions of its start and
  end; line right edge if a break follows), with 4 dp slop, nearest badge winning. getOffsetForPosition is still
  used for the name / deleted-line taps.
- Untested: not compiled here (no Android SDK).
