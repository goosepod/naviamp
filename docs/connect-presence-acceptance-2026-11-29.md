# Connect Presence Acceptance (#716) — 2026-11-29

Devices: Pixel 6a (phone, Android 17) and onn 4K Pro (Android TV 14), both running the `v2test`
build of `feature/716-connect-presence` on the same Wi-Fi network, with the test Navidrome server.

Method: both apps are driven through the ordinary product UI. Audio state on the TV is observed from
the TV's own Now Playing screen; the phone's local playback is read from its media session.

## Results

| Scenario | Result |
|---|---|
| Restart both apps: the TV shows Available with no code, and audio does not move | Pass after the discovery fix below: the phone stays on This device and the TV row reads "Available". A stale record from an earlier TV identity shows no status |
| Continue on TV from the picker while the phone plays | Pass: "Continue on onn 4K Pro Streaming Device" is asked first; after it, the phone pauses at 1:42 and the TV plays the same track from there |
| Continue on TV while the phone is paused, right after the app starts | Pass on retest (2026-11-30): the TV takes the queue paused at 1:42 and the phone names the TV as its playback device; Play on the phone then starts the TV there. The first run was partial (see Notes) |
| Rename the phone from the TV | Pass: the row dialog offers the name, Forget, Cancel and Save, with no reconnect action; the row then reads "Phone Test" |
| Forget the phone on the TV while it controls the TV | Pass: the row leaves the TV; the phone's row reads "Connect again", Devices shows "onn 4K Pro Streaming Device no longer has this device. Connect again with a new code.", and no reconnect attempt follows in 30 s |
| After the TV forgets the phone, the phone stops naming it | Pass on retest (2026-11-30): Now Playing drops "Playback device", the picker selects This device, and the TV row reads "Connect again" |
| Forget an old TV record on the phone | Pass: "Forgot onn 4K Pro Streaming Device." and the row is removed |
| Connect again with the TV's code | Pass: the TV shows the code with "Port 42430"; the TV appears in Nearby, the code connects, and the row returns to "Available" |
| TV device rows use the product vocabulary | Pass: "Plays music" and "Trusted"; no "Paired" |
| The picker opens the system Cast chooser | Pass: "Cast to a device" opens the Cast chooser with the network's Cast devices |

## Notes

- **Found and fixed during acceptance:** on Android, discovery resolved devices strictly one at a time
  with no limit, and a resolve for a device that had left the network (a cached "Naviamp Pixel 10a")
  stayed pending for 13 minutes, so the TV was never resolved and the picker showed no status. Each
  resolve now gives up after 10 s (cancelled with `stopServiceResolution` on API 34+), and Core's
  15 s refresh retries it.
- **Paused Continue after launch:** the first run connected without sending the queue. It happened
  while the phone still had a stale second record for the same TV, and after a stray tap on the
  progress bar. A shared test covers a restored, never-played queue and passes. On the retest with
  one TV record, the Connect log shows `QueueHandoffSent` and `QueueHandoffAcknowledged`, and the
  TV holds the queue paused. The new Continue and handoff trace events (`ContinueDropped`,
  `QueueHandoffBlocked`, `QueueHandoffNotAcknowledged`) will show the cause if it recurs.
- **Fixed:** after the TV forgot the phone, the phone's Now Playing kept naming the TV as its
  playback device. The phone now falls back to This device and clears the TV as last used.
- **By design:** while the TV app is in the background and idle (for example under the screensaver),
  it stops advertising, so the phone cannot show its status for a record saved before #716.
- **Not covered by these device tests:** Desktop ↔ Android TV (the Desktop app could not be built here
  without its native audio libraries), the in-app camera scan, two phones at once, and Continue when
  the TV lacks the queue's account ("Sign in … first"). Shared tests cover these flows.
