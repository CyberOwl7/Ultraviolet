# Chat: IRC when Twitch refuses the EventSub chat subscription (ChatSource.signedIn)

- Report (phone, same account watching on a tablet at the same time): chat reconnecting every ~11 s. Debug log:
  "Problem (EventSub)" then "Closed by Twitch (4003, connection unused)" each round, plus a 150-message gap fill.
  Twitch closes a WebSocket with no subscription ~10 s after its welcome; the chat subscription was refused each
  time (non-409: ChatRepository only emits Problem for a failed channel.chat.message). Twitch's reason wasn't
  logged; the second device sharing the account's EventSub allowance (same client ID) is the likely cause, unproven.
- Fix: signed in, ChatSource reads EventSub until a Problem starting with ChatRepository.CANT_READ, then drops the
  EventSub subscriptions (the socket closes if nothing else uses it) and reads the chat over anonymous IRC for the
  rest of that chat session (next open tries EventSub again). Logged: "Twitch refused EventSub chat (<reason>):
  reading this chat over IRC instead"; the Problem log line now carries the text (Twitch's / IRC's, no user content).
- Lost in IRC mode: EventSub-only parts of the signed-in chat (Shared Chat session events, own-channel polls /
  predictions / redemptions); sending, mod actions and replies go through Helix as before.
- Not done: retrying EventSub later in the same session; the next report's reason will tell whether worth it.
- Untested: not compiled here (no Android SDK).
