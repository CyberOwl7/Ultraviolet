# Audit of UI and settings

A first pass over the home screen's view models and the channel screen's shell; it was cut short, so this lists
what was fixed up to then.

## Fixed here
- `BrowseViewModel.refresh`, `FollowingPageViewModel.refresh` / `loadActivity`: a run counter; only the newest
  load's `finally` clears `refreshing` / `activityLoading`.
- `BrowseViewModel.refresh`: top streams `distinctBy { it.id }` (the grid is keyed by stream ID).
- `HomeScreen`: the two-minute reload skips while the process isn't `STARTED` (ON_RESUME reloads old lists).
- `ChannelViewModel.refreshStreamInfo`: waits until the screen is shown (`shown` is a flow now) and the process
  is `STARTED` before each read.

## Left as is
- Not written up: `AppNav`, `MainActivity`, Settings and its search index, the stream manager and OBS remote, the
  profile screen, onboarding, theme, wide-screen layouts.
