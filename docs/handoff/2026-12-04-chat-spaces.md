# Chat: spacing as on Twitch's website (display only)

- ChatSpacing.forDisplay (ui/channel) cleans the Text fragments ChatText draws: ASCII whitespace runs → one space
  (none at the start: the line has "Name: " before it), and a word made only of invisible characters (U+034F,
  U+200B–200D, U+2060–2064, U+FEFF, variation selectors, U+E0000 tags…) is dropped. From an announcement with
  "our ͏ socials"-style filler that showed a double gap; the website collapses it.
- Kept on purpose: invisible characters inside words (emoji ZWJ, FE0F, flag tags), non-ASCII spaces (NBSP,
  U+2800 braille art, U+3164), bidi controls (a lone RLO dropped would reorder text). Matches the web.
- Pieces are emptied, never removed: ChatText stacks zero-width emotes across a blank piece by index.
- m.text and m.fragments are untouched (copy, search, deleted text, bot-wave detection). Tests: ChatSpacingTest.
- Untested on a device (not compiled here).
