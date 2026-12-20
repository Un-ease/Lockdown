# Decisions

Use API 36 for compile and target because the user's phone runs Android 16. Minimum API 26 includes java.time. Use a local SDK path outside version control. Builds require a full JDK 17 or 21, including jlink. AGP 8.13 uses Gradle 8.13 per /websites/developer_android_build.

## Time model

- Day bits run Monday through Sunday from 1 to 64. Endpoints are exclusive. The start date owns the whole interval, even after midnight. Local times in a DST gap move forward by the gap. Repeated local times use the earlier offset.
- All overlapping rules must allow an app. Evaluate again at each constituent edge even if the union stays active. The preview covers seven local days. A continuous weekly block has no reliable end beyond the preview horizon.
- Smart morning uses the logical day containing the scheduled end. Before observing a wake it waits up to the next logical boundary. Future previews use the fixed end. Waking before the window counts within that logical day.
- A session uses elapsed durations. A clock anchor tolerates two seconds of drift. A reboot starts a new elapsed-time epoch.
- Default profiles can grant packages. An explicit child denial wins over inherited permission. Essential packages always win. A pass overrides all active schedules for its scope. Peeking requires every denying rule to permit it.

## Storage

Room stores one serialized policy snapshot so a process can never read half an import, a session without its commitment, or a pass without its reason. Event history uses indexed rows. DataStore holds theme and haptics. Device-protected storage is accessible to the app before unlock, including local history. Exclude the database from automatic backup. Avoid entering sensitive information in pass reasons. A delayed configuration is a single proposed revision. A subsequent immediate edit invalidates it to prevent stale changes from overwriting new ones.
