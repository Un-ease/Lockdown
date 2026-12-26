# Lockdown architecture

## Policy flow

```mermaid
flowchart TD
  A[Wall clock, uptime and boot count] --> B[Effective instant and retained zone]
  C[Room Snapshot] --> B
  C --> D[Rule windows and Pomodoro work intervals]
  B --> D
  D --> E[ScheduleEngine merge for status]
  D --> F[BlockPolicy.evaluate for one package]
  G[Essential roles and profile overrides] --> F
  H[Pass, domain and foreground budget] --> F
  F --> I[Blocked, until, peek]
  D --> J[Next rule edge, peek or pass expiry, pending change or midnight]
```

The pure Kotlin core uses epoch milliseconds for instants and local minutes for recurring rules. Range ends are exclusive. A derived Frame groups a consistent time, rules and role resolution. A profile denial wins over an overlapping grant. The UI renders the union but enforcement evaluates each constituent. Pending revisions apply only outside active windows. UI requests compare their original configuration to the latest one before editing.

## Enforcement flow

```mermaid
flowchart LR
  R[Boot, alarm, time, package or unlock] --> M[Coordinator mutex]
  S[Sticky foreground watchdog] --> M
  U[Compose actions, tiles and widget] --> M
  M <--> B[(Device-protected Room)]
  M --> A[Arm elapsed wakeup]
  A --> R
  M --> P[Publish Frame]
  P --> G[Guard: observe foreground peek changes]
  G --> H[Home and private BlockScreen]
  G --> M
  P --> N[Mute: snooze and record title]
  P --> D[Owner: journal and reconcile suspension]
  P --> Q[Priority mode and status surfaces]
  D --> B
```

Hilt supplies one coordinator, clock and store per process. Reconciliation persists the policy before issuing OS side effects. The owner writes a superset of packages and restrictions before management calls so an interrupted pass can restore them on retry. The SQL event table is separate from the snapshot. History is observational and can miss events across abrupt process death. A credential-protected preferences file holds the portable configuration. DataStore holds appearance. Glance receives a minimal status projection after unlock.

The launcher activity keeps a small page stack and swaps pages in a single frame. The block task is private, has its own affinity, and returns Home on Back. Health deep links never grant access directly. The OS owns permissions, service binding, direct boot, alarm quotas, device management and suspension exemptions.
