# Links from other apps: one instance

- MainActivity was singleTop: a VIEW intent from another app's task (Reddit) started a second MainActivity in that
  task, so the user had two Ultraviolets (one inside Reddit). Now singleTask: the intent goes to the existing
  instance in the app's own task via onNewIntent (MainActivity.takeVideoLinks / sendWebPagesToBrowser, then
  AppNav's new-intent listener → handleDeepLink). Single-activity app, so singleTask clears nothing.
- Back from a link now returns within Ultraviolet (or leaves it), not to Reddit: the usual singleTask behaviour.
- Watch: PiP entry/exit and returning from a browser login with singleTask (expected fine, untested on a device).
