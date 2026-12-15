# Subscribed channels skip the proxy on the subscription check, whatever the token says (AdFreeDecision)

- Report (beta.16 debug log): proxy on, a subscribed channel; "Subscription/Turbo check (Twitch API): subscribed=true,
  tier=1000", yet every start went "Playing through the proxy" with no login warning. Only path that fits:
  the playback token explicitly said subscriber=false, and `decide` let an explicit token "no" beat the check.
  The user then played the channel with the proxy off: no ads. So the token's flag no longer reflects subs
  (likely the same thing as Xtra issue #1066, Oct 2026, "ads on subscribed channel": apps trusting the flag).
- Decision: ad-free if the token says so OR the subscription answer (Helix first, website fallback; Helix "no" still
  beats the website in AdFreeBenefits) says subscribed / Turbo; anonymous tokens never. The ad filter still runs on
  direct streams, so a wrong "ad-free" costs a skipped ad at worst.
- Logs added: "Playback token says not subscribed, the subscription check says …" when they disagree, and
  "Not ad-free for the login (…)" when the login's stream isn't taken as ad-free (that case was silent).
- Untested: not compiled here (no Android SDK); WebSessionTest updated, not run. Check the next report on a subbed
  channel with the proxy on: expect the disagreement line, then "Ad-free for the login (Subscriber, …)".
- Open: if Twitch does start serving ads to subscribers via third-party tokens, revisit (the filter catches them).
