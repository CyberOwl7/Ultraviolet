# EventSub 429 "transports limit": leftover subscriptions on dead sessions (EventSubClient)

- Debug log (1.7.0-beta.3, #115's listing): the 3 slots were held by sessions opened 7224, 6716 and 901 min earlier,
  one subscription each (channel.shield_mode.begin, channel.chat.notification, channel.chat.message_delete), all
  "enabled". No device keeps a socket for days, and a live one has the full set: leftovers.
- Cause (in createAll): a create that finished after its session was left (socket dropped mid-setup, 4003 loops,
  network switches) was dropped without deleting it ("if (sessionId == session)"), and Twitch kept it enabled on
  the dead session indefinitely, counting that session as one of the user's 3 WebSocket connections.
- Fix: (1) such a subscription (session left, or its entry no longer registered) is deleted at once; (2) on a new
  session, at most hourly, deleteOrphans lists enabled subscriptions (Helix) and deletes those on other sessions
  opened over 12 h ago, logged ("Deleting N leftover EventSub subscription(s) ..."). Both clean-ups together hold
  the new session's creates for at most 4 s (Twitch's 10 s rule). EventSubClient got a log callback (AppModule).
- Risk: a real other device whose socket has stayed up over 12 h loses its subscriptions; it reconnects (4003) and
  resubscribes, worst case falling back to IRC. Unlikely on phones/tablets.
- Untested: not compiled here (no Android SDK).
