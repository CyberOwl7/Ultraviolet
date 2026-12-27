# Translating chat messages

*Translate* in a message's long-press menu shows the translation under the message. It is made on the phone: the text is never sent
anywhere, and no Google service is needed.

## The parts
- **Engine:** [bergamot-translator](https://github.com/browsermt/bergamot-translator), which Firefox translates pages with, as WebAssembly
  (`assets/translate/engine.wasm`, 5 MB, about 2 MB in the APK). It runs in a hidden web view (`translate/TranslateEngine.kt`, `assets/translate/page.html`
  and `worker.js`) that gets the app's own files only, nothing from the network. It keeps two models in memory and goes away after a
  minute without a translation.
- **Languages:** Mozilla's [models](https://github.com/mozilla/translations), the smaller ones Firefox uses on Android. Each goes from or to
  English; Spanish to German takes two. 15 to 40 MB each, downloaded once from Mozilla's public storage (storage.googleapis.com) after a tap that names the size.
  `translate/LanguageFiles.kt` checks each file's hash and keeps them in `files/translate/`. They aren't in backups.
- **Telling the language:** [eld](https://github.com/nitotm/efficient-language-detector-js) in the same page. Chat lines are short, so `Languages.guess`
  weighs its scores: the stream's own language counts most, languages common on Twitch more than rare ones, the user's own less.
  Japanese, Korean and Chinese are told by their characters. A wrong guess: tap the translation › *It's another language*.
- `translate/ChatTranslator.kt` holds what stands under which message, in memory only.

## Updating
```
node scripts/translation.js engine   # engine and detector, from npm (versions are in the script)
node scripts/translation.js models   # the list of language files Mozilla offers now
```
A newer model has a new hash, so phones ask to download that language again and drop the old files. Try the new models with the engine
first: it is from 2022, and a model made for a newer one may not load.

## Licences
Engine and models: MPL 2.0. eld: Apache 2.0. Both go with GPL 3.0; the notices are in `assets/translate/LICENSES.txt`.
