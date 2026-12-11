# Contributing

Thanks for helping. Relay is networking software, so correctness and honesty about limits matter more than features.

- Open an issue before large changes
- Keep Android API use to public, documented APIs; no reflection into hidden hotspot APIs
- Never log passwords, SSIDs, destinations or client traffic
- Add or update tests with every change to `core/network`
- Report real-device results (model, Android version, what worked) in issues; they are valuable
- Run `./gradlew testDebugUnitTest assembleDebug` before opening a pull request
- Follow the Kotlin official code style

By contributing you agree your work is licensed under Apache-2.0.
