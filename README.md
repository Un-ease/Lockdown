# Lockdown

[![Android build](https://github.com/Un-ease/Lockdown/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/Un-ease/Lockdown/actions/workflows/android.yml)
[![License: GPL-3.0-only](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)

Lockdown is an offline focus app for Android 8 and newer. During focus, Lockdown blocks recognized browsers and social apps by default, including Chrome, Instagram, TikTok and YouTube. Other apps stay available unless you block them. The same defaults apply to new installs. Google Play services stays available.

- **Plan your day.** Set a morning routine, schedule overnight blocks, or alternate work and breaks with Pomodoro.
- **Choose your limits.** Give different profiles their own app rules, cooldowns, daily peek budgets and emergency passes.
- **Keep your data local.** Lockdown has no Internet permission, accounts or analytics. Android can back up settings, and optional SMS alerts use your carrier. See [permissions and local data](#permissions-and-local-data).

Start with [soft setup](#soft-setup). For stronger enforcement on a device you own, read [the recovery guide](#i-locked-myself-out-help) before enabling Device Owner mode.

## Screenshots

| Home | Focus | Schedules | App rules | Stats |
|---|---|---|---|---|
| ![Time until work begins](docs/screenshots/home.png) | ![Active focus session in dark mode](docs/screenshots/focus.png) | ![Morning and work schedules](docs/screenshots/schedules.png) | ![App permissions during focus](docs/screenshots/apps.png) | ![Monthly focus insights](docs/screenshots/stats.png) |

Captured on an Android 15 emulator with sample activity.

## Install

Check [Releases](https://github.com/Un-ease/Lockdown/releases) for signed APKs. If none are available, build locally or open a successful [Android workflow run](https://github.com/Un-ease/Lockdown/actions/workflows/android.yml) and download the `lockdown-apks` artifact while signed in to GitHub. The debug APK is for testing. The unsigned release APK requires signing before installation. GitHub runners can generate different debug keys between builds, so use a consistent local signing key for long-term use.

For a local build use a full JDK 17 or 21, Android SDK Platform 36, Build Tools 36.0.0 and platform-tools. Supply `sdk.dir=/path/to/Android/Sdk` in ignored `local.properties` or set ANDROID_HOME. The Unix wrapper also accepts `jdk.dir=/path/to/jdk` when JAVA_HOME is unset.

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew test lint
```

GitHub Actions uploads debug and unsigned release artifacts. A push of a tag starting with `v` additionally signs and verifies an APK when the repository has secrets `KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`. The workflow does not create public releases.

Keep the signing key for upgrades. Do not switch between debug and release keys on a provisioned device. Test recovery on a spare phone first.

## Soft setup

1. Open Lockdown and follow the permission cards. Each card reports current status after returning from Settings. Skip optional features you will not use. On Android 13+ a sideload can require App info → menu → Allow restricted settings.
2. Turn on the Lockdown accessibility service. It checks visible application packages. For supported browsers it reads the address bar only when a domain list exists. It also checks protected Settings screens. Grant notification access to snooze distractions. Grant notifications for status and warnings.
3. Allow alarms and reminders and unrestricted battery use. On Xiaomi, Vivo, Oppo, Huawei and OnePlus also allow automatic launch and background activity. On Samsung add Lockdown to Never sleeping apps. Verify this manually in Health. Manufacturer settings vary.
4. Select optional starter windows. Start with Relaxed and a short test. In Apps, switch an app on to allow it or off to block it. Check the Blocked filter before starting. Lockdown uses known package names, Android's social category and generic web link handlers, so it can miss an app or classify it incorrectly. Tap the app label for per-app budgets or experimental browser domains. Keep the browser toggle off to filter it. Include bare domains like `example.org`. Subdomains match. The keyboard and current launcher should remain usable.
5. Create profiles in Apps. A child inherits Default unless you switch inheritance off. Explicit child choices override the default. Add rules in Schedules. For example a Sunday 23:00–01:00 rule includes Monday 00:30. The end is exclusive. During overlap every active rule must allow the app.
6. Smart morning uses the later of the fixed end and the first wake plus your chosen minutes. The default day starts at 04:00. Before a wake is observed an active smart window can last until the next day boundary. The future timeline assumes the fixed end. Alarm dismissal depends on the clock app. Unlock is more reliable.
7. Start a quick session or a work/break sequence in Home. An independent schedule still applies during breaks. A committed session runs to completion. To extend it start another session ending later. Add the Focus and Status tiles through Android's tile editor and the widget from the launcher.
8. In Settings choose your cooling period and emergency budget. Lowering protections requires free time, then a delay. Review pending changes before making another edit. A single-app pass from a block screen defaults to the blocked package. A blank package from Home opens everything for the pass duration. Enter a reason and confirm. Peeks count foreground time on peekable rules only. The friend PIN applies to weaker in-block changes and passes.
9. Check Health after reboot, system updates and permission changes. If accessibility is revoked, use the persistent warning to reopen the system settings. Android will not let the app grant itself access.

## Hard setup on your own device

Device Owner is device management, not ordinary administrator activation. Use a backed-up test device, not a managed work phone. Remove accounts, work profiles and extra users. A factory reset may be required. Complete setup without adding accounts, enable developer options and USB debugging, authorize your computer, install the APK, and open Lockdown first.

```sh
adb devices
adb shell pm list users
adb shell dpm set-device-owner org.lockdown/.admin.Admin
adb shell dpm list-owners
```

If Android requires a user argument on a system-user device, try `adb shell dpm set-device-owner --user 0 org.lockdown/.admin.Admin`. This does not bypass account or provisioning checks. If the component is unknown, check that the APK is installed for that user. An existing owner or an ineligible setup must be resolved before provisioning. Some versions lack `list-owners`; inspect `adb shell dumpsys device_policy`.

Check Settings → Device Owner setup and run a short test with all optional restrictions off. Test emergency access, calls, SMS, keyboard, launcher, scheduled release and reboot before strengthening anything. Do not place a real emergency call as a test. Android may exempt system apps from suspension. Package hiding is off by default and can interrupt background work. Disabling debugging prevents ADB recovery. Do not combine recovery restrictions until you have verified removal.

## I locked myself out, help

* Use Go Home and the normal dialer, SMS or emergency UI. A pass can temporarily restore app access. For an ordinary block, wait for the displayed end. For a smart morning unlock once after the day boundary. A friend PIN can be replaced outside focus after cooling. Device credentials are the biometric fallback. If the system no longer has a secure credential the settings gate is bypassed.
* Soft mode: in free time use Health or system Settings to disable the service and notification access. If only the UI is unavailable, an already authorized computer can reopen the app or accessibility screen.
* Hard mode: Settings → Device Owner setup → Begin 24-hour hard mode removal. Leave reminders enabled. After 24 hours finish outside focus. If the next week is continuous, wait for quick sessions to finish, then explicitly end continuous schedules before removal. Lockdown attempts to unhide, unsuspend, clear its restrictions and unblock uninstall before clearing ownership. Check owner status again.
* With USB debugging available, inspect the owner and reopen recovery. If the app is broken reinstall a corrected APK signed by the **same key** without deleting app data.

```sh
adb shell dumpsys device_policy
adb shell am start -n org.lockdown/.ui.MainActivity --es page Owner
adb shell am start -a android.settings.ACCESSIBILITY_SETTINGS
adb install -r path/to/same-key-update.apk
```

For a **test-only** administrator build Android can allow `adb shell dpm remove-active-admin --user 0 org.lockdown/.admin.Admin`. Ordinary releases and normal debug builds are not test-only. There is no universal ADB removal command for production owners. Never clear the database to try to unsuspend apps. Reboot, restore the same-key build and let it reconcile. If Android management is corrupted and no authorized recovery works, manufacturer recovery may require erasing the device and satisfying Factory Reset Protection. Keep backups outside the phone. No application can guarantee recovery from every firmware or storage failure.

## Bypass coverage

| Vector | Soft mode | Owner mode | Residual risk |
|---|---|---|---|
| Uninstall | Intercepts recognizable uninstall screens | Blocks own uninstall during focus | OEM dialogs and privileged tools |
| Force stop or clear data | Detects app details and selected controls | Optional apps-control restriction | Soft service cannot run after force stop |
| Disable accessibility | Detects sensitive screens and warns on disconnect | Suspension continues independently | Revoked service cannot re-enable itself |
| Revoke listener | Settings guard and warning | Suspended apps lose normal notifications | Existing banners and exempt notifications |
| Clock or timezone change | Active elapsed-time anchor and retained zone | Same policy | Reboot resets monotonic clock; wall-clock deadlines can move |
| Switch user | Per-user coverage only | Optional disallow add user and switch user on supported versions | Existing profiles and special OEM users |
| Safe mode | Third-party services may stop | Optional safe-boot restriction | Recovery and firmware tools |
| Other launcher | Detects launched foreground package | Suspends alternate launchable apps | Current launcher stays essential |
| Settings search | Matches sensitive screen names and app controls | Optional apps-control restriction | OEM UI, translations, embedded screens |
| Recents, split screen, freeform or PiP | Inspects visible application windows and sends Home | Suspension prevents normal launches | Snapshots and transient or inaccessible windows |
| Assistant, Lens or Share sheet | Checks destination package | Suspends denied destination | Embedded content in an allowed app |
| Open with or external links | Checks target window, optionally browser host | Suspends browsers except delegated exceptions | WebViews, hidden address bars, spoofed UI |
| New installs | Browser and social defaults, package broadcasts | Reconciles package suspension | Broadcast delays and OS exemptions |
| Debugging and reset | No OS control | Optional debugging and reset restrictions | Hardware recovery or root remains outside app control |

## Permissions and local data

| Capability | Purpose |
|---|---|
| QUERY_ALL_PACKAGES | Discover apps, roles and installed package metadata |
| RECEIVE_BOOT_COMPLETED | Reconstruct policy before and after unlock |
| FOREGROUND_SERVICE | Keep the visible watchdog running |
| FOREGROUND_SERVICE_SPECIAL_USE | Declare watchdog use on Android 14+ |
| POST_NOTIFICATIONS | Status, health, new apps, reminders and optional summary |
| SCHEDULE_EXACT_ALARM | Wake near boundaries, with inexact fallback |
| REQUEST_IGNORE_BATTERY_OPTIMIZATIONS | Request a user-approved battery exemption |
| BIND_ACCESSIBILITY_SERVICE | Android-only binding for foreground enforcement |
| BIND_NOTIFICATION_LISTENER_SERVICE | Android-only binding for notification snoozing |
| ACCESS_NOTIFICATION_POLICY | Optional priority mode for starred callers and alarms |
| BIND_DEVICE_ADMIN | Protect the administrator receiver |
| BIND_QUICK_SETTINGS_TILE | Protect the two system tiles |
| SEND_SMS | Optional fixed alerts for passes, service loss and removal; carrier charges apply |
| SYSTEM_ALERT_WINDOW | Optional background activity launch assistance; no overlay is drawn |
| PACKAGE_USAGE_STATS | Optional access shown in Health; peeks use accessibility, so this can stay off |
| USE_BIOMETRIC and USE_FINGERPRINT | Settings authentication through Android |
| WAKE_LOCK | Background infrastructure included by the widget library |

The device-protected Room database contains policy, event history, pass reasons and optional notification titles, package names and times. Titles expire after seven days or when the digest is disabled. Never put secrets into reasons. Android backup includes portable configuration and appearance only. The SMS destination, friend PIN verifier, event history and management journal stay local. Android backup and a document provider you select may transfer files outside the phone. No app-level network permission is required. Import checks the schema and friction rules. Use only trusted backups.

## FAQ

**Why did a notification sound?** Android delivers alerts before a listener can snooze them. Ongoing services, media, calls and alarms are exempt. DND is optional and may silence allowed notifications too. Android 15+ uses an app-owned rule.

**Why is a blocked app absent from stats?** A suspension can prevent any foreground event. Stats reflect observed attempts. A focus session is one contiguous interval of active blocking. Streaks count days with completed intervals. Week and Month use trailing 7 and 30 days. Saved time is an estimate. Adherence counts observed scheduled windows without an early stop or pass.

**Why is the status time approximate?** The OS can defer alarms in deep idle. The widget and tiles use minute-level updates. A recurring union with no end within the preview has a rolling horizon. The owner suspension message is controlled by Android.

**Do I need a network connection?** No. The build downloads dependencies. Runtime uses local Android APIs. SMS alerts require a SIM and explicit permission.

See [decisions](DECISIONS.md), [architecture](ARCHITECTURE.md) and [contributing](CONTRIBUTING.md).
