# Easier to use: a pass over the whole app

Read as: interface, usability, speed, security and clean-up across the app. Earlier passes (PRs 129 to 133) had covered most of it, so this one
went for what people run into. Nothing ran on a phone; it was drawn and tapped through in the container (light theme, a 340 dp
phone with 1.5× text, a tablet).

## What changed
- **Settings search leads to the setting.** `ui/settings/SettingTarget.kt`: a result sets the target, the page's list goes down until the row with
  that name is laid out, and the row lights up. `Heading`, `SettingText` and `LinesBox` take part by themselves; a new kind of row needs
  `Modifier.searchTarget(name)`. A result that is no row of its own opens the page at its top.
- Back from a result returns to the results, back again clears the search. The main list keeps its place.
- **Screen readers:** roles and selected states on tabs, menus and rows; page titles are headings (`BarTitle`); the video has a name and an action that
  shows or hides the controls (a past video's could not be brought back before); sliders have a name and a value; the time before controls
  hide follows the phone's accessibility setting (`controlsTimeout`).
- "Moderation" shrinks instead of being cut, the Follow button stays within the channel page's margin, a nameless linked video has no empty header.
- **Less work:** a past video's controls no longer recompose four times a second, and their clock stops while the app is out of sight.
- **Clean-up:** `ui/common/ValueSlider.kt`, `ui/common/Sheets.kt`, `launchToEnd` in `background/SafeScopes.kt` (instead of `launch(NonCancellable)`).

## Looked at and fine
- Changes of PRs 132 to 137, read by hand: no bug found. Exported components, pending intents and web views are as in the audit of Dec 31.
- 229 libraries against osv.dev: only Guava 33.3.1 (through Media3), known and out of reach here; Media3 1.11.2 still brings it.
- What the live player does each second is already as little as it can be without measuring on a phone.

## Left
- Six compiler warnings: deprecated `ListItem` and `PasswordVisualTransformation`, and Media3's own.
- Nine texts that had stayed English (`send_again*`, `lurk_priority*`, `tip_menu`) and the new `player_picture` and `video_seek` were translated by hand in all 14 languages: run `harvest.py` before `build.py` the next time.

## To check on a phone
- Settings: search "catch-up", tap the result: the page scrolls there and the row lights up. Back: the results. Back: the list.
- Settings: scroll down, open a page, go back: the same place.
- TalkBack: on a past video wait until the controls hide, then double-tap the video: they come back.
- Sheets (emote details, hype train, moderation view) open and close as before.
