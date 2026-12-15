# First-run intro and tips

- `onboarding/OnboardingPrefs.kt` (own DataStore `onboarding`: `intro_done`, `tips_on`, `next_tip`) and
  `onboarding/Tips.kt` (plain logic, `TipsTest`). The intro shows by itself only on a fresh install: with no saved
  answer, `firstInstallTime == lastUpdateTime`; an updated app is marked done without showing it.
- `ui/onboarding/Onboarding.kt`: `IntroHost` (full-screen dialog with a pager, drawn in `MainNav` over everything,
  not in PiP), `TipCard` (last item of Following › Live and Browse › Top Categories), `onboardingSettings()` under
  Settings › Appearance (start screen part). `Intro.showing` holds the update dialog; `Intro.requested` is Settings'
  "Show the intro again".
- Tips: `TIPS` list, picked by a counter taken once per process (`TipViewModel`), so every list shows the same tip
  until Next tip. Add new tips at the end. `needsLogin` tips are skipped for guests.
- Not checked on a device: intro layout on small screens and landscape, the tip card's place in the grids.
