# Whisper history from twitch.tv

- `core/twitch/.../gql/GqlWhispers.kt`: inline GQL documents (no persisted hash) under the web client ID with the
  web login: `currentUser.whisperThreads(first, after)` with nested `messages(first)`, and
  `whisperThread(id: "<smaller id>_<larger id>").messages(first, after)`. Edges come newest first; parsed oldest
  first, deleted whispers left out. Any GraphQL error is an error, never an empty page.
- Integrity: other clients report the first page of either list works with the web login alone and pages with a
  cursor need `Client-Integrity`; `withIntegrity` retries once with a token grabbed from Twitch's page (when the
  automatic grab is on). Not checked against gql.twitch.tv from the container (Twitch hosts blocked).
- `Whispers`: `refreshHistory()` on opening the list (at most once a minute), `readConversation()` once per run on
  opening a conversation, `loadOlder()` per conversation cursor (`older`, memory only). `mergeLines` dedupes by
  Twitch ID, and a live/sent line (no ID) against Twitch's copy by side + text within 5 minutes. In-memory lines are
  no longer capped; `save()` keeps the last 500 per conversation.
- The web login must be the same account as the app login (`currentUser.id`), else nothing is merged.
- Twitch's unread counts and read/archive mutations are not used: unread stays the app's own.
- Not checked on a device.
