# Chat identity sheet (claude/chat-identity)

- All reads and changes go through the website's GQL with the twitch.tv web token (written-out queries, no
  operationName field: TwitchUnblock notes Twitch refuses a mismatched one). Shapes are the same in three
  open-source clients: bajerino (Chatterino fork, TwitchGql.cpp getVanityState/select*/deselect*), Chatone
  (TwitchVanityClient.kt), TwitchUnblock (ChatIdentity.swift).
  - Read: `currentUser { chatColor selectedBadge availableBadges }` + `user(login) { id self { selectedBadge
    availableBadges } }`. Role, sub and prediction badges are left out of the pickers (as Chatone/bajerino do).
  - selectGlobalBadge / deselectGlobalBadge, selectChannelBadge (isSuccessful) / deselectChannelBadge (input:
    channelID; only bajerino has it), updateChatColor (input: color).
- Colour: preset sends Twitch's name first ("BlueViolet", as twitch.tv does), then the hex; done only when
  chatColor reads back as the hex (Twitch silently keeps the old one for a custom colour without Turbo/Prime,
  heatsync-extension's finding). Integrity refusal → Helix PUT chat/color if the login has user:manage:chat_color
  (new optional scope, Scopes.chatColor; no re-login banner).
- Channel override choices: the channel's own pickable badges plus the global ones (untested whether Twitch takes a
  global badge as a channel one). A "selected" sub badge in user.self is treated as no override.
- The button shows only with the twitch.tv login; it reads the identity once per channel screen.

Untested (no SDK/account here): every request, integrity on these mutations with the web client ID, the read-back
timing for colours. Debug log tag "identity".
