# Codebase-wide /simplify cleanups (shared helpers, dead code, chat hot-path caching), plus integrity-grab crash guard and sticky auto-claim pause

## Untested
- Nothing compiled or run: this container has no Android SDK and Gradle couldn't resolve its plugins. Build and run the tests (`Run tests.cmd`) before merging.
- Watch for: Kotlin name resolution of the new `app.ultraviolet.twitch.str`/`obj` (explicit imports beside `live.obj`), the shared `ChoiceMenuRow` settings row, and the `act` helper in `ChannelModViewModel`.

## Decisions
- Only behaviour-preserving cleanups. `ChoiceRow` stays as a wrapper because `PipSettingsSection` passes resource-ID labels.
- `ChatDecor.merged` caches badge merges; ChatDecor is `remember`ed by its callers, so the cache hits. The cache is pure memoisation, so it doesn't break `@Immutable`.
- Auto-claim: `claimNeedsPage` makes the integrity fallback sticky; other points problems no longer overwrite its message.

## Skipped (would change behaviour)
- Plain `Box` instead of `BoxWithConstraints` for emotes (fractional px could flip `emoteScale` at 32/64 px).
- Dropping the first `refreshStreak` at channel open (it's the only read in chat-only viewing).
- `TwitchPublic` using `gqlData` (its exception type and message would change).
- Countdown `clock` over an hour, settings-row padding drift, three mute toggles, test-only APIs (`blockAll`, `getChatters`, `bestVariant`, `RoomEmotes.isLoaded`, `SevenTvCosmetics.userCount`).

## Open (larger redesigns)
- One integrity-token path inside the GQL client, plus a shared GQL error envelope.
- EventSub client: stop re-creating refused subscriptions; signal the refusal with a typed event, not text.
- Injected `StreamSource.resolve`, one hidden-WebView helper, `rememberNow`/`clock` in ui/common.
- Chat: batch the `ChatLog` writes, re-resolve only rooms whose emotes changed, pre-filter IRC lines for flags.
- ShareStreakDialog fallback in a Composable scope (lost on rotation); async theme read at startup.
