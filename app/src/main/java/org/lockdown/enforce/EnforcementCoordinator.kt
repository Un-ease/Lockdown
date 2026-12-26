package org.lockdown.enforce

import android.app.*
import android.content.*
import android.os.*
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.lockdown.R
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.lockdown.service.*

@Singleton
class EnforcementCoordinator @Inject constructor(
    @param:ApplicationContext val c: Context,
    val store: Store,
    private val clock: Clock,
    private val owner: DeviceOwnerEnforcer,
    private val soft: AccessibilityEnforcer
) {
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            android.util.Log.e("Lockdown", "Reconciliation failed", e)
            Notices.warn(c)
        }
    )
    val frame = MutableStateFlow<Frame?>(null)
    val needsAttention = MutableStateFlow(false)
    val packageRevision = MutableStateFlow(0L)
    private var defaultsRevision = -1L
    private var defaults = emptySet<String>()
    private var backedUp: Config? = null
    private var lastPurge = 0L
    private val lock = Mutex()
    private val alarms get() = c.getSystemService(AlarmManager::class.java)
    private val boot get() = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
    private val unlocked get() = c.getSystemService(UserManager::class.java).isUserUnlocked

    fun sync() {
        scope.launch { reconcile() }
    }

    suspend fun reconcile(wake: Boolean = false, visiblePeeks: Set<String>? = null, change: (Frame) -> Snapshot = { it.s }) = lock.withLock {
        val elapsed = SystemClock.elapsedRealtime()
        val wall = clock.millis()
        val n = boot
        val saved = store.get()
        val now = saved.anchor?.effective(wall, elapsed, n) ?: wall
        val old = saved.alignDeadlines(now, elapsed, n)
        val zone = old.anchorZone?.takeIf { now < (old.anchor?.until ?: 0) }?.let(ZoneId::of) ?: ZoneId.systemDefault()
        val essential = Packages.essential(c)
        val revision = packageRevision.value
        if (unlocked && defaultsRevision != revision) {
            defaults = Packages.defaultBlocks(c)
            defaultsRevision = revision
        }
        val blocks = if (defaultsRevision < 0) org.lockdown.core.policy.BlockPolicy.commonBlocks else defaults
        fun build(s: Snapshot) = Frame(s, now, zone, essential, blocks)
        val charged = old.peekDurations(elapsed, n)
        val accounted = if (charged.isEmpty()) {
            old
        } else {
            old.copy(
                used = old.used + charged.mapValues { (pkg, ms) ->
                    (old.used[pkg] ?: 0L) + ms
                }
            )
        }
        var s = change(build(accounted))
        if (!s.seeded && unlocked) {
            val restored = store.restoreConfig()
            if (restored != null) s = s.copy(config = restored, onboard = true)
            s = s.copy(seeded = true)
        }
        val date = now.local(zone).toLocalDate()
        val day = dayOf(now, zone, s.config.options.boundary).toString()
        if (wake && day !in s.wakes) s = s.copy(wakes = s.wakes + (day to now))
        s = s.copy(
            wakes = s.wakes.filterValues { it >= now - 4 * DAY },
            passes = s.passes.filter { it.end > now - 8 * DAY },
            sessions = s.sessions.filter { it.end > now }
        )
        if (date.toString() != s.peekDay) s = s.copy(peekDay = date.toString(), used = emptyMap())
        if (s.pending != null) s = s.applyPending(now, build(s).on)
        val f = build(s)
        val eligible = if (Guard.connected && f.on) {
            (visiblePeeks ?: old.peeking).filterTo(mutableSetOf()) { f.decision(it).peek }
        } else {
            emptySet()
        }
        s = s.copy(peeking = eligible)
        val tracked = f.active.filterNot { it.rule.id.startsWith("focus:") }.associate { it.rule.id to it.end }
        for ((id, end) in old.tracked) {
            if (id !in tracked) {
                val kind = if (now >= end && id !in old.interrupted) "adherent" else "interrupted"
                store.dao.log(Event(kind, minOf(now, end), id))
            }
        }
        val interrupted = if (s.passes.any { now in it.start until it.end }) {
            tracked.keys
        } else {
            old.interrupted.intersect(tracked.keys)
        }
        s = s.copy(tracked = tracked, interrupted = interrupted)
        val since = old.activeSince
        if (!f.on && since != null) {
            val end = minOf(old.anchor?.until ?: now, now)
            store.dao.log(Event("session", end, duration = (end - since).coerceAtLeast(0)))
        }
        val missing = unlocked && s.onboard && !Guard.connected
        if (missing && !s.missing && elapsed > 120000) Notices.sms(c, f.options.contact, R.string.alert_service)
        s = s.copy(
            anchor = if (f.on) Anchor(now, elapsed, n, f.until!!) else null,
            anchorZone = if (f.on) zone.id else null,
            activeSince = if (f.on) since ?: now else null,
            cooldown = if (f.on) s.cooldown else null,
            deadlineClock = if (s.pending != null || s.removal != null || s.cooldown != null) Anchor(now, elapsed, n, now) else null,
            missing = missing && elapsed > 120000
        )
        store.update { s }
        for ((pkg, ms) in charged) {
            store.dao.log(Event("peek", old.anchor!!.wall, pkg, duration = ms))
        }
        val current = build(s)
        val prior = frame.value
        frame.value = current
        if (current.on && (prior?.active != current.active || prior.s.passes != s.passes || prior.config != s.config)) {
            Mute.instance?.sweep()
        }
        arm(current, elapsed)
        val nm = c.getSystemService(NotificationManager::class.java)
        val critical = missing || !Mute.connected || !nm.areNotificationsEnabled() ||
            (current.options.dnd && !nm.isNotificationPolicyAccessGranted) ||
            (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) ||
            !c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
        needsAttention.value = s.onboard && critical
        if (needsAttention.value) Notices.warn(c, missing) else nm.cancel(2)
        if (s.onboard) Notices.send(c, 1, Notices.status(c, current))
        soft.reconcile(current)
        runCatching { owner.reconcile(current) }.onFailure { Notices.warn(c) }
        if (unlocked) runCatching { quiet(c, store, current) }.onFailure { Notices.warn(c) }
        if (s.removal != null && now - s.lastReminder >= 6 * 60 * MIN) {
            Notices.send(c, 4, Notices.base(c, c.getString(R.string.reminder)).setContentIntent(c.openIntent("Owner")).build())
            store.update { it.copy(lastReminder = now) }
        }
        if (unlocked && s.onboard) {
            if (backedUp != current.config) {
                store.backup(current.config)
                backedUp = current.config
            }
            runCatching { updateSurfaces(c, current) }.onFailure { android.util.Log.w("Lockdown", "Widget", it) }
            val week = BlockPolicy.weekStart(now, zone, 1)
            if (f.options.summary && s.lastSummary < week) {
                if (s.lastSummary > 0) {
                    val count = store.dao.attempts(week.local(zone).minusWeeks(1).toInstant().toEpochMilli(), week)
                    Notices.send(c, 5, Notices.base(c, c.getString(R.string.weekly, count)).setContentIntent(c.openIntent("Stats")).build())
                }
                store.update { it.copy(lastSummary = now) }
            }
        }
        if (wall - lastPurge >= 15 * MIN || wall < lastPurge || prior?.options?.digest != f.options.digest) {
            store.dao.purge(if (f.options.digest) wall - 7 * DAY else Long.MAX_VALUE)
            lastPurge = wall
        }
        current
    }

    private fun arm(f: Frame, elapsed: Long) {
        val pi = PendingIntent.getBroadcast(c, 0, Intent(c, Tick::class.java), PendingIntent.FLAG_IMMUTABLE)
        // Maintenance can wait for the phone to wake. Never replace the policy alarm with a watchdog.
        val watchdog = PendingIntent.getBroadcast(c, 1, Intent(c, Tick::class.java), PendingIntent.FLAG_IMMUTABLE)
        val time = elapsed + (f.transition - f.now)
        if (f.on || f.s.onboard) {
            alarms.set(AlarmManager.ELAPSED_REALTIME, elapsed + 15 * MIN, watchdog)
        } else {
            alarms.cancel(watchdog)
        }
        val type = AlarmManager.ELAPSED_REALTIME_WAKEUP
        try {
            if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) {
                alarms.setAndAllowWhileIdle(type, time, pi)
            } else {
                alarms.setExactAndAllowWhileIdle(type, time, pi)
            }
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(type, time, pi)
        }
    }

    suspend fun focus(minutes: Int, rest: Int = 0, cycles: Int = 1, locked: Boolean = false) =
        reconcile { f -> f.s.copy(sessions = f.s.sessions + Session(f.now, minutes, rest, cycles, locked)) }

    suspend fun pass(pkg: String?, reason: String) {
        val f = reconcile { f ->
            require(f.on && reason.isNotBlank() && Friction.canPass(f.now, f.zone, f.s.passes, f.options.refill, f.options.weekly))
            f.s.copy(passes = f.s.passes + Pass(pkg, f.now, f.now + f.options.passMinutes * MIN, reason.trim()))
        }
        store.dao.log(Event("pass", f.now, pkg.orEmpty(), reason.trim()))
        Notices.sms(c, f.options.contact, R.string.alert_pass)
    }

    suspend fun packageChange(pkg: String, added: Boolean) {
        packageRevision.value++
        var installed = added
        reconcile { f ->
            val hiddenTime = f.s.hiddenInstalls[pkg]
            if (hiddenTime != null) {
                val sameInstall = runCatching { c.packageManager.getPackageInfo(pkg, 0).firstInstallTime }.getOrNull() == hiddenTime
                if (sameInstall || (!added && pkg in f.s.hidden)) {
                    installed = false
                    return@reconcile f.s
                }
            }
            fun clean(config: Config) = config.copy(
                profiles = config.profiles.mapValues { it.value.copy(overrides = it.value.overrides - pkg) },
                options = config.options.copy(budgets = config.options.budgets - pkg, domains = config.options.domains - pkg)
            )
            f.s.copy(
                hiddenInstalls = f.s.hiddenInstalls - pkg,
                config = clean(f.config),
                pending = f.s.pending?.let { it.copy(config = clean(it.config)) },
                passes = f.s.passes.filterNot { it.pkg == pkg }
            )
        }
        if (installed && pkg !in Packages.essential(c)) Notices.send(c, 3, Notices.base(c, c.getString(R.string.new_app, Packages.label(c, pkg))).build())
    }

    suspend fun requestRemoval() {
        val f = reconcile { it.s.copy(removal = it.s.removal ?: it.now) }
        Notices.sms(c, f.options.contact, R.string.alert_remove)
    }

    // If a repeating union has no gap for a full week, explicitly end that schedule first.
    suspend fun remove(endContinuous: Boolean = false) {
        reconcile { f ->
            check(f.now - checkNotNull(f.s.removal) >= DAY)
            if (endContinuous && f.on && f.until!! >= f.now + 7 * DAY && f.s.sessions.isEmpty()) {
                f.s.copy(config = f.config.copy(rules = f.config.rules.map { it.copy(enabled = false) }), pending = null)
            } else {
                f.s
            }
        }
        lock.withLock {
            val f = checkNotNull(frame.value)
            check(!f.on && f.now - checkNotNull(f.s.removal) >= DAY)
            owner.reconcile(f)
            val s = store.get()
            check(s.hidden.isEmpty() && s.suspended.isEmpty() && s.applied.isEmpty())
            owner.clear()
            store.update { it.copy(removal = null) }
        }
        sync()
    }
}
