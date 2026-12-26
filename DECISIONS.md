# Decisions

Use API 36 for compile and target because the user's phone runs Android 16. Minimum API 26 includes java.time. Use a local SDK path outside version control. Builds require a full JDK 17 or 21, including jlink. AGP 8.13 uses Gradle 8.13 per /websites/developer_android_build.

## Time model

- Day bits run Monday through Sunday from 1 to 64. Endpoints are exclusive. The start date owns the whole interval, even after midnight. Local times in a DST gap move forward by the gap. Repeated local times use the earlier offset.
- All overlapping rules must allow an app. Evaluate again at each constituent edge even if the union stays active. The preview covers seven local days. A continuous weekly block has no reliable end beyond the preview horizon.
- Smart morning uses the logical day containing the scheduled end. Before observing a wake it waits up to the next logical boundary. Future previews use the fixed end. Waking before the window counts within that logical day.
- A session uses elapsed durations. A clock anchor tolerates two seconds of drift. Keep cooling, removal and cooldown deadlines on elapsed time within the current boot. A reboot starts a new elapsed-time epoch. Wall time is needed across boots.
- Default profiles can grant packages. An explicit child denial wins over inherited permission. Essential packages always win. A pass overrides all active schedules for its scope. Peeking requires every denying rule to permit it.

## Storage

Room stores one serialized policy snapshot so a process can never read half an import, a session without its commitment, or a pass without its reason. Event history uses indexed rows. DataStore holds theme and haptics. Device-protected storage is accessible to the app before unlock, including local history. Exclude the database from automatic backup. Avoid entering sensitive information in pass reasons. A delayed configuration is a single proposed revision. A subsequent immediate edit invalidates it to prevent stale changes from overwriting new ones.

## Android limits

- Device Owner manages launchable packages, including those previously hidden by this app. Suspending arbitrary headless packages risks disabling phone and system infrastructure. Android can exempt some packages. Leave system components visible; only hide requested non-system targets. The public DevicePolicyManager suspension API takes no dialog object. Use the admin support message, not kiosk lock task.
- Reading an address bar is experimental. Delegate configured browser and peek exceptions to a connected Guard. Without Guard the owner suspends them. The listener snoozes clearable alerts with cancel as fallback. A listener cannot always prevent the first sound. On Android 15+ DND changes use an implicit rule.
- The warning notification opens accessibility settings on tap. Background activity launches and restarting a revoked service are restricted. Broken permission states remain repairable from Health. The stock alarm dismissal action is not universal. Prefer USER_PRESENT. Treat the clock app dismissal broadcast as a best-effort signal, since Android does not authenticate a universal alarm dismissal event.
- Keep a sticky foreground service. Request a non-waking watchdog after 15 minutes and a separate wakeup at the next policy edge. Android can defer maintenance while asleep. Only an active, pinned widget needs minute updates while the screen is on. Alarm quotas still apply. Reevaluate package state even if the broadcast is delayed. Freeze the schedule zone for the current merged window when timezone changes.

## UI and recovery

- Use one fixed day and night palette drawn from the Horizon artwork instead of wallpaper colors, so the artwork, block screen and controls match. The block screen is always night.
- Each screen or dialog has at most one Primary button. Lists use Item and Toggle rows inside a Group. Show app labels, never package names, outside app details. Clock times follow the phone's 12 or 24 hour setting.
- Swap pages without a navigation host. Navigation Compose keeps the old page drawn for two frames even with transitions disabled, which shows as a ghost. Keep the last loaded app list, stats and theme so a page never opens blank.
- Use the daily build type on your own phone. It runs at release speed but keeps the debug key, so it updates a debug install in place.
- Edit a schedule on the Schedules page, not in a dialog. Home hides the start controls while a quick session runs.

The activity for normal navigation is separate from a private, excluded block task. Never display private app or alert details over the keyguard. Settings use the device credential as biometric fallback. A lost friend PIN can be reset outside focus after the cooling period. Keep the SMS recipient and friend PIN verifier out of portable exports and preserve both on import. Hard mode removal waits 24 hours. For an otherwise continuous weekly schedule and no outstanding quick session, the explicit recovery button ends the schedules before clearing owner status.

## Measurement and distribution

- Use an indexed event history and draw charts with Compose Canvas. A session is a contiguous focus interval. Count peek activity by distinct package and day and sum elapsed foreground intervals. Persist the active set and use the next budget expiry as a policy edge. If the process dies without seeing an app switch, the last visible app can accrue time until recovery, capped by its remaining allowance and the current block. Adherence uses completed scheduled windows. An overlapping pass marks a window interrupted even if the app was never opened.
- Android backup only includes a sanitized configuration copy and DataStore appearance. Do not back up the operational database. Restored settings preserve no recipient or PIN verifier. JSON import has a 1 Mi-character limit.
- Glance brings in WorkManager for widget infrastructure. Remove its network-state permission. Do not enqueue workers for policy transitions.
- Use guarded legacy tile launching before API 34. The minSdk 26 alarm behavior differs from the API 31 user-controlled exact alarm grant. Health checks the latter only on supporting versions.
- Android lint's package query warning is scoped to the explicitly requested permission. The legacy tile overload uses a local lint exception for pre-34 systems. ktlint uses Android style and allows grouped imports and Compose naming. Detekt checks selected correctness, coroutine, exception, performance and style rules.
