# Share the watch streak in chat (ViewerGql.shareStreak, ShareStreakDialog)

- Stacked on claude/streak-first-count (#87): both change parseWatchStreak; this PR contains #87's commits.
- Data: RewardList's milestone already has `id` and `shareStatus` (test fixture: "SHAREABLE"); WatchStreakInfo keeps
  them, `shareable` = count > 0, an id, and status SHAREABLE (or CAN_SHARE, as another tool's notes say).
  ChannelChatViewModel.refreshStreak publishes it as `shareableStreak` (the offer goes after a share; re-read 5 s on).
- Request: raw GQL `mutation ShareViewerMilestone($input: ShareViewerMilestoneInput!) { shareViewerMilestone(input:
  $input) { milestone { id } error { code } } }` with input { channelID, milestoneID } (from rangermix/TwitchDropsMiner
  PR #241, untested live there too), through withIntegrity like the bonus claim. Shared = a milestone back, no error.
- Message: not known whether the input takes one. Sent as input.message; if Twitch's GraphQL rejects that field
  (rejectsMessage: "message" + "not defined"/"unknown field"/...), the share goes again without it
  (SharedWithoutMessage) and the dialog sends the message as a normal chat line (ChannelViewModel.send).
- UI: PointsRow's actions ("Claim on Twitch's page", "Share streak") now share a line of their own under the
  points/problem: a FlowRow aligned to the end, so on the narrow landscape chat panel they wrap instead of squeezing.
  The dialog: AlertDialog capped at 560 dp (tablets), content scrolls (landscape with the keyboard up), message up to
  500 characters, progress on the button, errors inline, toasts on success.
- Untested: everything live (not compiled here, no Android SDK). Check the debug log line "Watch streak share (N): …"
  and what Twitch shows in chat with and without a message; adjust the message field name if Twitch names it otherwise.
