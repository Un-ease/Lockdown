# Lockdown milestones

Build and run tests after each milestone. Fix failures before advancing. Commit each passing milestone separately.

1. Bootstrap Gradle and Android, then implement and test the pure Kotlin schedule engine, policy, friction, and clock handling.
2. Persist rules, profiles, settings, events and recovery state with Room, DataStore and direct-boot storage.
3. Coordinate accessibility, device owner, alarms, notification muting and recovery. Verify emergency access and reversibility.
4. Build the Compose screens, onboarding, permissions, settings, friction and block flows. Add UI tests.
5. Add stats, tiles, widget, shortcuts and notification actions.
6. Document setup, recovery, platform limits, decisions and architecture. Add licensing and distribution metadata.
7. Configure CI and static checks. Run assembleDebug, test and lint, then record real-device checks.
