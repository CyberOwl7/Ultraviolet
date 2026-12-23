# Review of the interface overhaul, the speed-ups and the security check

A review of everything merged after the whole-app clean-up (#71, #72, #73). Five bugs fixed; nothing ran on a phone.

- `IncomingIntent.channelLink` kept only the channel's name, so `StreakWorker.LURK_PARAM` never reached
  `ChannelChatViewModel`. It is the only query parameter that gets through: a new one on the app's own links has to be
  added there.
- Addresses from outside are read with OkHttp's `toHttpUrlOrNull` in `ChannelPageLinks.inCheckout` and
  `ChatLinks.channelLogin`. `java.net.URI` throws on characters Chromium leaves as they are (`|`, `{`).
- `ChannelPageLinks.isAnyonesPage`: a payment provider's pages that its customers make (`buy.stripe.com`,
  `paypal.com/paypalme`, …) stay in the view only when the checkout itself leads there, not from the chat page.
- `FollowingPageState.activityFailed` tells schedules that couldn't be read from ones still loading.

## Left as is
- The list of shared payment pages can't be complete: other providers' checkout links can be shared too. The line above
  the page names the site.
- `EventSubClient`: a second collector of the very same subscriptions that joins while they are being created isn't told
  `Subscribed`. Its messages arrive all the same; it was like that before.

## To check on a phone
- [ ] Streak reminder › Lurk, with the app closed and open: the stream starts muted, as a lurk.
- [ ] Subscribe up to the bank's check: it stays in the app.
- [ ] Get Bits up to PayPal's page: it stays in the app.
- [ ] Following › Activity in flight mode after the follows have loaded: an error with Try again.
