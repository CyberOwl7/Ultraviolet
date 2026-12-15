# Minute-watched reports past ad-blocking DNS (MinuteWatched + DnsOverHttps)

- Report: with AdGuard DNS the debug log said "Minute-watched report failed: Failed to connect to
  spade.twitch.tv/<ip>:443"; AdGuard off fixed it; ControlD's p2 filter never broke it. Spade (Twitch analytics)
  is on ad/tracker lists, and AdGuard also blocks Twitch's disguised spade hosts by following their CNAME to
  spade.sci.twitch.tv (AdguardTeam/cname-trackers#39), so a different spade address wouldn't help.
- Fix: the phone's DNS first; on an IOException (blocked address, a block page failing TLS, ...) the same report once
  more through a client whose Dns is DnsOverHttps (Cloudflare 1.1.1.1 JSON API, then Google 8.8.8.8, reached by IP;
  A records only, 0.0.0.0/127.x ignored), and that way for the rest of the run. If that fails too, back to the
  phone's DNS next time (the network may have changed). Only these reports, only with the setting on; all other
  traffic (and the user's ad blocking) untouched. Debug log: "...sending it with spade looked up over HTTPS".
- Limits: a VPN-style blocker app that also blocks DoH endpoints still stops it ("(also with DNS over HTTPS)" in the
  log). Cloudflare/Google learn the name spade.twitch.tv is looked up.
- Rejected: okhttp-dnsoverhttps (a new dependency for one host name); allowlisting in AdGuard (per user, and the
  disguised hosts rotate; `spade.sci.twitch.tv` / `spade.twitch.tv` can be allowed there by hand).
- Untested: not compiled here (no Android SDK); DnsOverHttpsTest (parser) added, not run. Check with AdGuard on.
