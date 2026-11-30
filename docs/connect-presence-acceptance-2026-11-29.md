# Connect Presence Acceptance (#716) — 2026-11-29

Devices: Pixel 6a (phone) and onn 4K Pro (Android TV), both running the `v2test` build of
`feature/716-connect-presence` on the same Wi-Fi network, with the test Navidrome server.

Method: both apps are driven through the ordinary product UI. Audio state on the TV is observed from
the TV's own Now Playing screen and the phone's picker status. Results are filled in by hand after each
scenario.

## Results

| Scenario | Result |
|---|---|
| Restart both apps: the TV shows Available with no code, and audio does not move | Pending |
| Continue on TV from the picker | Pending |
| Forget on the TV: the phone then shows "Connect again" | Pending |
| Rename the TV from the TV, then Forget it from the TV | Pending |
| The picker opens the system Cast chooser | Pending |

## Notes

- **Not covered by these device tests:** Pending.
