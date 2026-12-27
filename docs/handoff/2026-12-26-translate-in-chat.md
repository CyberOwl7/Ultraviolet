# Translations under chat messages

*Translate* no longer leaves the app: the translation shows under the message, made on the phone. How it works: `docs/translation.md`.

## Choices
- **On the phone, not a web service**, so chat text stays private as before, and there is no key, cost or limit.
- **Firefox's engine, not Google's ML Kit:** ML Kit is closed source and the README promises no Google Play Services.
- **Only when asked**, message by message. Translating a whole chat by itself isn't built; the engine is quick enough for it.
- Emotes, links and the name a message is addressed to aren't translated, as they are seen in the message above.
- Deleted messages lose their translation. Event cards (a resub's message) have no long-press menu, so no Translate either.
- The hint from the stream's language is there on the channel screen, not in multi-view or past videos.
- New texts are English only for now.

## Checked
The page, engine and detector ran in desktop Chromium with real models (Spanish, Japanese, Turkish, Croatian and others): about a second for the
first message, 20 to 100 ms for the next. Downloads, waiting messages and failures have tests. The screens were drawn in Robolectric.

## To check on a phone
- [ ] Hold a Spanish message › Translate › Download: the percent goes up, then the translation shows. The next one comes at once.
- [ ] How long the first translation takes, and whether the video stays smooth meanwhile.
- [ ] A message in the middle of a busy chat: the list keeps following the newest message.
- [ ] Translate again after a minute without one (the engine starts anew), and after leaving and reopening the app.
- [ ] Settings › Chat › Translate to: another language than English (two downloads); removing a language.
