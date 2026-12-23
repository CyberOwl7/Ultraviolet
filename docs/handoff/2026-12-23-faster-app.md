# Faster app

A pass over start-up, lists, chat, player, network and background work for wasted effort. Behavior is unchanged. It has not run on a device yet.

- **Answers off the main thread** (`Http.kt`): view models ask Twitch from the main thread, and the body was read and parsed
  there. `call.await { response -> }` reads on OkHttp's thread, `parsing { }` parses on `Dispatchers.Default`. Use both for
  anything new that has a body; plain `await()` is for answers without one, or callers already in the background.
- **Images have their own queue** (`UltravioletApp.imageHttp`): OkHttp sends five requests to a host at once, and the emote
  pre-loading holds four. Same connection pool, own `Dispatcher`.
- **`ChatText`**: emotes and cheers get their size from the text size. No `BoxWithConstraints` in chat lines: it composes a
  second time for each one.
- **`EmoteMatch.mayMatch`** goes before anything that ranks emotes: one pass, no allocation.
- **`EventSubClient`**: three subscriptions are created at once, in the client's scope. A collector that leaves meanwhile
  takes back its references (before, they stayed and the socket with them).
- **`PlaybackService`**: the two loops that run every second rest while no stream is loaded. `DataUsage` looks every 15 s
  instead of 5 s while no traffic moves.

Measured on a desktop JVM, not a phone: a 100-stream answer over a slowed local connection held the calling thread for 42 ms
before and 0.6 ms now; suggestions among 4,900 emotes took 2.0 ms per letter before and 0.7 ms now, with the same results.

## Looked at and left
- `UltravioletApp.onCreate` builds about a dozen singletons. Some must exist from the start and some need the main thread;
  worth a start-up trace on a phone before anything moves.
- The theme is read with `runBlocking` in `MainActivity`, so the first frame has the right colors.
- Copies of one animated emote each decode their own animation: Coil doesn't share them.
- `CardFrame` records each screen as it draws, for the picture behind the shrinking player.

## To check on a phone
- [ ] Following and Browse: pull to refresh while scrolling.
- [ ] A channel with a large 7TV set, opened for the first time: emotes and badges in the first lines, cheers, zero-width emotes.
- [ ] Typing `:` and a few letters in a large channel.
- [ ] Open and leave channels quickly; chat of the last one connects.
- [ ] Stop a stream, wait, start another: latency and stats show, and a stalled stream still recovers.
- [ ] Settings › Data saver: today's use still counts up.
