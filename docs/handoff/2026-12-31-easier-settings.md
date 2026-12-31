# Another pass through the interface: logical and easy

Asked for: "Run another check through the GUI. Ensure all is logical and easy to use." About 100 screens were drawn in Robolectric with the
whole app against a pretend Twitch (412 dp, dark; a channel also in landscape; signed in and as a guest). Nothing ran on a device. The
video player with a picture, light theme and tablets were not looked at again.

## What changed
- **Settings pages** (`SettingsScreen.kt`, `SettingsPages.kt`): what moved is in `changelog.d/easier-settings.md`. Only the places changed, no
  stored key. `SettingsPage.LiveEvents` is new. `SettingsSearchIndex` moved along.
- **`SwitchRow` with `enabled`:** for a setting another one decides for now. "Save missed streaks" uses it while auto-lurk is on; the stored
  choice stays and counts again once auto-lurk is off.
- **Back on the player** with the mini player off: "Mini player" isn't offered, and a stored one shows as "Close the player", which is what
  happens. The stored value isn't changed.
- **Start screen** (`HomeScreen.kt`): a page without categories is headed with its own name. The bars follow the finger only, not the fling:
  Compose can start a fling with a small step the other way.
- The new headings and summaries are translated in all languages, by hand in `values-*/strings.xml`. Run `harvest.py` before the next
  `build.py` of the translation tools, or they are lost. No native speaker has read them.

## Left alone
- The floating Rewards and Bits buttons over the chat, the points bar, the long summaries: chosen before.
- "Settings › Player" in a tip means *Player controls*.

## To check on a device
- [ ] Settings: each page opens, and what you had set is still set.
- [ ] Scrolling Following or Settings down hides the tab bar, and it stays away until you scroll up.
- [ ] Mini player off: back on a playing stream closes it.
