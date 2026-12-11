# Security policy

## Reporting a vulnerability

Please do **not** open a public issue. Use GitHub's "Report a vulnerability" (private security advisory) on this repository. Include the device, Android version, steps and impact. You should get an acknowledgement within a week.

## Scope

In scope: the proxy server (request parsing, access control, destination filtering), credential handling, anything that lets a device outside the sharing network use Relay, or lets clients reach the phone or its LAN.

Out of scope: traffic from apps that ignore the proxy, and weaknesses in Android's own Wi-Fi Direct or hotspot implementations.
