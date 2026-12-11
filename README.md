# Relay

Open-source Android app for sharing your Wi-Fi or mobile connection with other devices through a local HTTP proxy. A transparent, ad-free alternative to NetShare, built with Kotlin, Jetpack Compose and Material 3 (Material You).

> **Status: 0.1.0, untested on real hardware.** The code has not yet been verified on physical devices. Read [Known limitations](#known-limitations) and [docs/HARDWARE_TESTING.md](docs/HARDWARE_TESTING.md) before trusting any behaviour described here.

## How it works

1. Relay creates (or detects) a Wi-Fi network for your other devices.
2. It runs an HTTP / HTTPS (CONNECT) proxy on that network.
3. The proxy opens its outgoing connections on a specific Android `Network`: your Wi-Fi, your mobile data, or your VPN.
4. Other devices join the network and set Relay as their Wi-Fi proxy (the QR code and the Connect screen walk them through it).

| Sharing network | What it is | Needs |
|---|---|---|
| **Wi-Fi Direct** (default) | A WPA2 group named `DIRECT-xx-...` | Wi-Fi on, Wi-Fi Direct hardware |
| **Local-only hotspot** | Android `LocalOnlyHotspot` (no internet of its own) | Location on (Android 12L-), hotspot + Wi-Fi concurrency for repeater mode |
| **System hotspot** | You enable Android's hotspot / USB / Bluetooth tethering | Nothing; Relay adds its proxy |

Connection modes: **Wi-Fi repeater** (upstream = Wi-Fi) and **Mobile data** (upstream = cellular). Optional **Route through VPN** sends proxy traffic through the active VPN.

## Features

- Dashboard with animated status, session timer, live download/upload graph, upstream/downstream/clients overview
- Connect screen with Wi-Fi QR code, proxy QR code, copy buttons, share sheet, per-OS instructions (Android, iOS, Windows, macOS, Linux) and manual setup
- Devices screen: clients seen by the proxy (IP, duration, up/down, state), local rename, proxy-level block/unblock
- Statistics: speed, totals, uptime, latency (optional), interruptions, recent proxy problems, local history; KB/s, MB/s or auto
- Settings: theme, dynamic color, accent presets, mode, sharing type, port, timeout, notifications, VPN routing, history controls
- No ads, accounts, analytics or telemetry. The only self-initiated traffic is the optional latency check (off by default)

## Receiver mode (full-device tunnel for Android)

On the receiving phone: join the sharing Wi-Fi, open Relay, tap **Receive through another Relay (VPN)**, check the detected address (for Wi-Fi Direct usually `192.168.49.1`) and connect. Relay uses Android's `VpnService` with a small user-space TCP/IP stack: every TCP connection becomes an HTTP CONNECT tunnel through the host's proxy, and DNS is forwarded as DNS-over-TCP. UDP other than DNS (QUIC/HTTP3, games, calls), ICMP and IPv6 are not carried.

## What Relay does not do

- **Other devices (PCs, iPhones) must set the proxy by hand.** Only Android phones running Relay can tunnel every app (see Receiver mode). Apps on other devices that ignore the proxy will not work.
- **It cannot turn Android's own hotspot on or off.** That API is privileged. Relay does not use reflection or hidden APIs.
- **It does not know your clients' names or MACs.** Android hides DHCP/ARP data from apps, so the device list is built from proxy connections. Names are only those you set yourself.
- **Local-only hotspots have no internet.** Clients reach the internet only through the proxy.
- **VPN sharing is best-effort.** With *Route through VPN* on, proxied traffic uses the VPN; everything else is out of Relay's control. Relay warns when a VPN is active but bypassed.

## Requirements

- Android **8.0 (API 26)** or newer (minimum is set by `LocalOnlyHotspot`); targets API 35
- Android Studio Ladybug (2024.2) or newer, JDK 17

## Build

```bash
git clone <your repo url>
cd Relay
gradle wrapper --gradle-version 8.9   # one-time: generates gradlew and gradle-wrapper.jar, then commit them
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew connectedDebugAndroidTest   # needs a device or emulator
```

The wrapper JAR is not included in this scaffold, so run the `gradle wrapper` step once (CI installs Gradle 8.9 itself). Installable APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Architecture

Single Gradle module, package-level separation (easy to split into modules later):

```
suhareb.relay
├── domain/              models and enums
├── data/                DataStore settings, local history
├── core/designsystem/   Material 3 theme, shared composables, traffic chart
├── core/network/        ProxyServer, UpstreamMonitor, hotspot providers, CapabilityChecker
├── core/permissions/    runtime permission rules
├── core/util/           formatting, QR
├── service/             SharingController (session owner), SharingService (foreground), Notifications
└── feature/             home, connections, devices, statistics, settings (Compose + ViewModels)
```

MVVM with Kotlin Flow. Dependency injection is a small hand-written `AppContainer` (no kapt/ksp). The long-running session lives in `SharingController` (application scope), so it survives UI changes. Room is intentionally not used: the only persisted data is preferences and a short history list, both in DataStore.

## Security model

- Proxy binds to the sharing interface address only (never the wildcard), accepts only private/link-local clients, and refuses destinations in loopback, private, link-local, multicast and unique-local ranges so clients cannot reach the phone or your LAN
- Request line, headers and sizes are validated; header size is capped (16 KiB); idle and head timeouts apply; connection count is capped
- Passwords come from Android (Wi-Fi Direct, hotspot), are new every session, kept in memory only, and never logged
- Report issues via [SECURITY.md](SECURITY.md)

## Screenshots

Add screenshots to `docs/screenshots/` (home, connect, devices, statistics, settings) and link them here.

## Roadmap

- [ ] Verify on real devices; publish a compatibility table
- [ ] Per-client names via Wi-Fi Direct group info
- [ ] SOCKS5 support
- [ ] VPNService-based full-device routing (optional, clearly separated)
- [ ] ViewModel, permission and lifecycle tests with fakes
- [ ] Localisation (strings are currently inline English)
- [ ] Split into Gradle modules

## Known limitations

- Not compiled or run in the environment where it was generated; expect small fixes on first build
- Wi-Fi SSID of the upstream may show as "Wi-Fi" because Android requires precise location to read it
- Network interface names (`p2p-*`, `ap*`, `swlan*`) vary by manufacturer; discovery may fail on some phones
- Blocking a client applies at proxy level only
- IPv6-only upstream networks are untested

## Contributing and licence

See [CONTRIBUTING.md](CONTRIBUTING.md) and [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md). Licensed under the [Apache License 2.0](LICENSE).
