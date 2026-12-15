# Wording: "phone" → "device" in user-facing text

- User's request: the app runs on tablets too. All strings (res/values*) and the few user-facing Kotlin texts
  (ChannelViewModel "Earlier messages (kept on this device)", NetworkDiagnostics, IntegrityGrabber's debug line).
- Kept: login_no_browser "on any phone or computer" (it means another gadget, reads right). Code names (Source.Phone,
  targetPhoneMs) and the PhoneAndroid icon on "Save on device" are unchanged.
- New strings should say "device" (or "this device") rather than "phone".
