# EventSub "websocket transports limit exceeded" with one device: log who holds the slots (ChatSource)

- Report (phone, 22:37, "not connected on any other device"): right after the app started, the chat subscription got
  429 "number of websocket transports limit exceeded" (Twitch: 3 WebSocket connections per user for one client ID);
  the IRC fallback (#108) took over. The app itself opens one shared socket (EventSubClient, closes after the last
  subscriber), so two or more other sockets of this client ID + user were open: unknown which.
- Candidates: the tablet's Ultraviolet alive in the background with a channel screen in its back stack (chat flows
  in viewModelScope keep subscribing while the activity lives), sockets Twitch still counts after an unclean drop
  (network switch: half-open until Twitch notices), another app with the same client ID (Zxtra opens EventSub for
  chat and live notifications, but presumably has its own client ID).
- This branch: on that refusal, ChatSource lists this app's enabled subscriptions (Helix GET eventsub/subscriptions,
  new getEventSubSubscriptions; EventSubSubscription.transport) and logs each WebSocket session: how long ago it
  opened, its subscription types and broadcaster IDs.
- User: still refused with the tablet force-closed and the app uninstalled from the head unit. Likely mechanism on
  one device: the phone switches Wi-Fi ↔ mobile often; a socket lost with its network can't be closed, Twitch counts
  it until its keepalives time out (TCP, a quarter hour or more), and the app opened a new session each time.
- Fix: EventSubClient keeps the subscription ids of its own lost sessions ([stale], from Outcome.Lost) and deletes
  them right after the next welcome, before creating the new ones; leaving the last subscription deletes them too
  (was: rely on the close, which can't reach Twitch without network). Only this app's own ids: never another
  device's. EventSubClientTest's fake server answers DELETE.
- Next: with the log, either release EventSub while the app is in the background (if it's our own other device) or
  delete stale sessions' subscriptions (only if clearly stale: risks ping-pong with a real second device).
- Untested: not compiled here (no Android SDK).
