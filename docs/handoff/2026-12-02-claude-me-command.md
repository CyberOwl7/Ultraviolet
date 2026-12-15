# /me command and /me message style (claude/me-command)

- Sending: Twitch's Send Chat Message API has no /me, so MeCommand sends it over chat IRC (IrcActionSender: one
  short WebSocket per message: PASS/NICK, JOIN, PRIVMSG with \u0001ACTION, wait 2.5 s for USERSTATE or NOTICE).
  Typed /me is caught before the mod command router, which used to treat it as an unknown mod command.
- IRC needs chat:read + chat:edit. Added as Scopes.ircChat, requested at login but not in Scopes.all, so older logins
  get no re-login banner. Token order: the app login if it has those scopes, else the twitch.tv sign-in when it is
  the same account; neither → "log out and in again, or log in to twitch.tv" in chat.
- Receiving: EventSub gives text "\u0001ACTION ...\u0001" (fragments are clean, stripped anyway); IRC already flagged
  it. Now ChatMessage.action (IRC no longer sets messageType "action", so highlighted /me keeps its highlight).
- Style: ChatDisplayPrefs.meStyle (Italic default, as Twitch; Colored = name colour; Both), applied in buildChatText.

Untested (no SDK here): the IRC send on a device, both token routes, reply tag on /me, NOTICE refusals shown in chat.
Open: if Twitch is slow to answer, a refusal after 2.5 s is missed and the send counts as done.
