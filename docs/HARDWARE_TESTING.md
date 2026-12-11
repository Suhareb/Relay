# Testing on real hardware

Emulators do not provide Wi-Fi Direct, hotspot or real tethering interfaces. A passing emulator run says nothing about networking. Test on physical phones.

## Automated

- `./gradlew testDebugUnitTest` runs the proxy server (CONNECT tunnelling, malformed input, size limits, destination and client policy, blocking), parser, formatting and QR payload tests on the JVM with loopback sockets
- `./gradlew connectedDebugAndroidTest` runs the navigation smoke test on a device

## Manual matrix (record results per device)

For each of: Android 8-9, 10-12, 13, 14, 15 and at least two manufacturers.

| # | Scenario | Expect |
|---|---|---|
| 1 | Wi-Fi repeater + Wi-Fi Direct; join from a laptop; set proxy; browse HTTPS | Pages load; Devices shows the laptop |
| 2 | Mobile data + Wi-Fi Direct with the phone's Wi-Fi connected to nothing | Works; upstream label says "Mobile data" |
| 3 | Local-only hotspot, repeater mode, on a phone with and without STA/AP concurrency | Blocked with a clear message on phones without it (API 30+) |
| 4 | System hotspot on, then start sharing | Proxy binds; error text if hotspot is off |
| 5 | Permissions denied, then granted | Banner explains; start works after grant |
| 6 | Wi-Fi off / mobile data off before start | Clear error, no crash |
| 7 | Turn off the upstream while sharing, then back on | Warning appears, interruption count rises, traffic resumes |
| 8 | VPN active, Route through VPN off, then on | Warning shown; verify the client's public IP is the VPN's when on |
| 9 | Client app that ignores proxy (e.g. some games) | Does not work; documented |
| 10 | Large download for 10 min with the screen off | Foreground service keeps running; graph and totals correct |
| 11 | Stop from notification, from the app, and via session timeout | All tear down the network, proxy and notification |
| 12 | Port already in use | Clear error naming the port |
| 13 | Two or more clients at once; block one | Blocked client's new and open connections drop |

Verify from a client that `http://<host>:<port>` opened directly in a browser returns the "Relay is an HTTP proxy" message, and that the proxy is unreachable from the upstream Wi-Fi network (use another device on that LAN).
