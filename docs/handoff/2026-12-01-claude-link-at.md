# Chat links with "@" (ChatText.appendTextRun)

- Report (announcement): "https://www.youtube.com/@ShorkSeven" linked only up to the "@", the rest bold.
- Cause: EventSub splits the message into fragments; Twitch makes "@ShorkSeven" a Mention fragment, and each
  fragment was drawn on its own, so ChatLinks only saw "https://www.youtube.com/".
- Fix: consecutive Text/Mention fragments are drawn as one text: links found in the joined text (they win), the
  mention ranges outside links in bold. Not for messages with Bits when cheermotes are loaded (the per-fragment path
  keeps the anonymous-chat cheer-word matching).
- Untested: not compiled here (no Android SDK).
