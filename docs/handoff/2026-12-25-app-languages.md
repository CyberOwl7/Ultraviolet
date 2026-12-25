# The app in other languages (2026-12-25)

All texts are resources, and the app speaks Brazilian Portuguese, French, German, Russian, Spanish, Swedish and Ukrainian
besides English. The rules for texts are in `docs/DEVELOPMENT.md`, "Texts and languages".

## What and where

- `language/AppLanguage.kt`: the choice in Settings › Appearance. Android 13+ keeps it (`LocaleManager`); below that the app
  wraps the contexts of the application, activity and services, and sets `Locale.setDefault`.
- `core/twitch` has no resources: it names its sentences (`text/CoreText.kt`, `CoreText` and `CoreCount`), the app fills in the
  words (`language/AppTexts.kt`, `strings_core.xml`).
- `values-<code>/strings.xml`: one file per language with every text, in the order of the English files.
- `TranslationsTest`: every language has a line in `locales_config.xml`, only names that exist in English, the plural form
  "other", and the same placeholders. It doesn't ask for a translation of every text.
- Rows of buttons became `FlowRow`, bar titles `BarTitle` (gets smaller before it is cut off), and the four lists of the own
  channel scroll sideways, because translated names are longer.

## Decisions

- Address: informal in German, Spanish, Swedish and Portuguese (du, tú, du, você), polite in French, Russian and Ukrainian
  (vous, вы, ви). Words Twitch itself uses in that language are kept
  ("puntos de canal", "Kanalpunkte", "points de chaîne").
- Stay English: the debug log and report (they are for reading by a developer), the technical reason inside an error, and
  sentences that come from Twitch.
- A new feature adds its English texts only; the translations can follow. Untranslated texts show in English.

## Untested

- Drawn in simulated Android 14 at 360 dp wide, signed out: about 40 screens in each language, looking for cut-off, broken and
  untranslated texts. Screens that need a login (stream manager with data, moderation queues, whispers) were not.
- Choosing a language: simulated Android 9, 12 and 14, not a phone.
- No native speaker has read the translations.

## To check on a phone

- [ ] Settings › Appearance › Language: another language, then back to the phone's; the same in Android's settings (13+)
- [ ] The go-live notification, the widget and the launcher shortcuts after changing the language
- [ ] A signed-in evening in your own language: anything odd, cut off or still English
