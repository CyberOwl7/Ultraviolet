# Tappable links in chat (ChatLinks, ChatText.appendLinked)

- Detection (ChatLinks.find): http(s):// or www. addresses, or bare ones with a short list of common TLDs
  (twitch.tv/x, youtu.be/x, example.com); trailing sentence punctuation dropped, a ")" kept when the link opened one;
  not the domain of an e-mail. The TLD list is short on purpose: "Mr.Me", "go.to", "file.txt" stay plain text.
- Text fragments only (emotes, mentions, cheers untouched), in chat lines and event cards (buildMessageText).
  LinkAnnotation.Url in colour only (light blue on dark / blue on light), no underline (user's choice, as on Twitch).
- Opening: AppNav provides LocalUriHandler = ChatLinks.Handler. twitch.tv/<channel> (also m./www.) -> the app (same
  intent as the user card's "open channel"); other twitch.tv pages and subdomains (clips, /videos, /settings) ->
  Browser.open (Twitch's app claims every twitch.tv link); anything else -> ACTION_VIEW (browser or e.g. YouTube),
  Browser.open if nothing handles it. The handler is app-wide, so StreamManagerScreen's uriHandler uses it too: its "Edit clip" page now opens in
  the browser, not Twitch's app.
- Taps: a link tap is consumed by the text, so the line's own tap (user card) doesn't fire; long press still opens
  the message menu. Not checked on a device: the link may also open when the finger lifts after a long press (the
  line's long press cancels the link's click only if a move event comes in between).
- Untested: not compiled here (no Android SDK); ChatLinksTest added, not run (regex checked separately).
