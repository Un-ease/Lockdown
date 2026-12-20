# Contributing

Use JDK 17 or 21 and SDK 36. See README.md for local configuration. Keep core free of Android imports. Submit conventional commits under GPL-3.0-only. Add tests for new policy branches and migration tests before changing Room schemas.

Run `./gradlew assembleDebug test lint ktlintCheck detekt`. Use `./gradlew connectedDebugAndroidTest` only with a disposable, freshly wiped emulator. The tests replace app policy. Never run them against a personal phone.

For enforcement changes verify allowed dialer, SMS, emergency UI and keyboard access, active and inactive restarts, package install and removal, overlapping rules, offline operation, Doze, access revocation and owner removal. Use a spare device, avoid sending actual SMS or placing emergency calls, and restore policies before uninstall. Do not commit local data, keys, notification content, screenshots with personal information or APKs.
