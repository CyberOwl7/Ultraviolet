# Stats boxes fit narrow rows (landscape beside chat)

- Landscape beside chat, boxes are narrower than in portrait: "catching" alone didn't fit, so the second line broke
  mid-word ("catchin / g up"), and "1080p60" was cut ("1080…"). subtitleLines() became boxFit(): from the longest
  texts each box can show it picks a value scale (a value too wide shrinks all values) and a subtitle scale (the
  longest single word — words split at ordinary spaces, keepUnits joins numbers and units — must fit its box), then
  1 or 2 subtitle lines at that size. One fit for all boxes, so sizes don't jump as texts change. Floor 0.75×.
- Rejected: TextAutoSize (counts a mid-word break as fitting), hyphenation (still splits "catching").
- Untested on a device (not compiled here).
