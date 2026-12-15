# Code review fixes (after PRs 159-164)

- AppNav's new-intent listener now strips FLAG_ACTIVITY_NEW_TASK before NavController.handleDeepLink. With
  MainActivity singleTask (#159) every link from another app arrives with NEW_TASK, and handleDeepLink then
  finishes the activity and restarts it with CLEAR_TASK (Navigation's own code), which ended the playing stream
  (MainNav's onDispose closes the player). Notifications (NEW_TASK too) had the same restart before. Now the
  deep link navigates on top of the current back stack.
- ChannelChatViewModel: StreamRedeemStore is read once per channel (loadSeen) before the first change. Before,
  it was only read in openRewards if the in-memory state was still empty, so an own redemption told by the user
  points topic beforehand made the sheet skip the saved state and the next put overwrote it.
- Reviewed without changes: PiP sheet hiding (#160), multi-view per-ear audio (#163), chat follow while typing.
- Untested on a device: link from Reddit while a stream plays should keep it playing and open the channel.
