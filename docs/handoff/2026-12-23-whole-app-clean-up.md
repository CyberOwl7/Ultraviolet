# Clean-up and review of the whole app

A pass for reuse, simplicity and wasted work, then a code review, over every module.

## Shared interface parts
- `ConfirmDialog` (ui/common) runs `onDismiss` before `onConfirm`: don't use it where dismissing cancels the action
  (`BackupSection`, `LurkSetup`) or opens another dialog (the link reminder in `DropsWindow`).
- `MainActivity` alone sets the status bar's icons. A screen whose top is black calls `LightStatusBarIcons()`, which only
  counts itself in `screensOverBlack`.
- `rememberFullscreenToggle(activity)` is null where Android ignores an app's rotation; callers hide the button then.
- `BackTopBar`, `ChipChoices`, `RemovableChips`, `rememberCopy`, `Browser.openOrTell`, `Loading`, `QuietNote`.
- `strings.xml` has one string for each plain action (`cancel`, `close`, `save`, `try_again`, `refresh`, `delete`,
  `load_more`, `undo`, `share`): use those before adding one for a screen.
- `SettingsSearchIndexTest` reads the sources and fails when a settings row is missing in `SettingsSearchIndex`.
