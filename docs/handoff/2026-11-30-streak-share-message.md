# Streak share: message in the notice (messageBody), Share button on the left

- Report (screenshot): sharing with a message gave the plain "watched N consecutive streams and sparked a watch
  streak!" notice and the text as a separate chat message. So Twitch refused the input's `message` field and the
  fallback (SharedWithoutMessage: share without it, then send the text to chat) ran.
- Fix: ShareViewerMilestoneInput takes the message as `messageBody` (input is milestoneID, channelID, messageBody,
  per the schema of another open-source Twitch client, namecallfilter/flow, which sends it there; facts only). The
  rejectsMessage fallback stays in case Twitch refuses it too.
- Untested live: whether the notice now shows the text (the user's next share will tell). If it still comes apart,
  the debug log has no line for the refusal yet; logging first.reason in shareStreak would show Twitch's answer.
- Share button: the actions line (Claim on Twitch's page, Share) is start-aligned, padding end only, so the button
  text lines up with the balance (12 dp). "Under the streak" was the other option; not done, since the streak's
  position moves with the balance width.
- Streak share cards (user's report: star icon): EventSub's channel.chat.notification calls them `watch_streak`
  (object watch_streak { streak_count, channel_points_awarded }, per Twitch's EventSub chat reference); NoticeKinds
  only knew IRC's `viewermilestone`, so EventSub shares were OTHER (star, Twitch's system text). Now WATCH_STREAK,
  and ChatParser aliases streak_count to "milestone", so the card reads like the IRC one (flame, orange, "X is on a
  watch streak of N streams") and WatchStreaks.remember records the user's own shared count from EventSub too
  (it never did). If Twitch's wording is preferred on the card, use line.text in ChatRows.headline for WATCH_STREAK.
- Untested: not compiled here (no Android SDK).
