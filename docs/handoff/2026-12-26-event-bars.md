# Event bars, richer hype trains, extensions

What twitch.tv shows around a stream, as native parts of the app: a strip over the chat, a "What's on" window, and the channel's
extensions. Reads were checked against Twitch signed out; two real extensions drew in the app's host page in a desktop browser.
Screens were drawn in Robolectric. Nothing ran on a phone or with a login.

## How it works
- **Gift sub event** ("Level 2, 2 more gift subs"): Twitch calls it a promo train, `channel.hypeTrain.promoExecution`. The level it
  shows is the API's minus 1; gifts left = (goal - progression) / what one gift counts for. 180 of 222 live channels had one that day.
  The API has neither the event's name nor its look: those come from `events/events.json` (`EventBook`).
- **`events/events.json`** is read from the default branch on GitHub (`events/EventBooks.kt`: ETag, a cached copy, the copy in the build).
  Bars in it may bring their own read-only GraphQL question, asked signed out; `EventBarGql` refuses mutations. **It is live for
  everyone as soon as it is merged.** The format is in `events/README.md`.
- **`ChannelNowGql`** asks for all wanted parts in one request. If Twitch refuses a part, that one is left out until the next start.
- **Hype trains:** `HypeTrainGql` for what the socket's messages don't have (kind, conductors, rewards, record).
- **Extensions:** `assets/extension_host.html` holds Twitch's own frame (`supervisor.ext-twitch.tv`) and passes messages between it and
  `ExtensionSession`. The page is loaded with twitch.tv as its base address, because the frame only draws there; nothing of
  twitch.tv is loaded and it has no login. Cookies and storage are a web profile of their own, wiped at logout.
- An extension can ask for a follow, Bits or the user's ID. `ExtensionSession` turns each into a question; nothing is
  sent without a yes. Bits go through the same guarded client as cheers.

## Choices
- Everything is on by default; five switches in Settings › Live events.
- Sponsors are marked as advertising. The app doesn't report to Twitch that one was seen.
- Multi-view has the richer hype trains, not the strip or the extensions.
- New texts are English only, as usual for a new feature. The event list itself has all 15 languages.

## Guesses to confirm
- Sponsors and charity drives: no live channel had one; read as the website's code does.
- Treasure, Mythic, Golden Kappa and Treasure Chest trains: only regular and Community trains were seen live.
- Extensions always hear "playing, not muted". Overlays without a phone page may look odd; the list says so.
- "Open on Twitch's website" uses the popout address `/popout/<channel>/extensions/<client id>/panel`.

## To check on a phone
- [ ] The strip shows the same level and gifts left as Twitch's app, and moves when someone gifts.
- [ ] × closes one page only; it stays closed after leaving the channel.
- [ ] Extensions: a panel draws, scrolls and takes text with the keyboard open; "Reload" works; closing it stops its sound.
- [ ] twitch.tv login: an extension's follow and "share who I am" ask first, and then work. A small Bits product, if you want to try one.
- [ ] A hype train: kind, time and rewards match Twitch's.
- [ ] Settings › Twitch check: the rows for events, event list, hype trains and extensions are green.
