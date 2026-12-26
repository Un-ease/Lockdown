package org.lockdown.enforce

import java.time.ZoneId
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.Snapshot

data class Frame(val s: Snapshot, val now: Long, val zone: ZoneId, val essential: Set<String>, val defaultBlocks: Set<String> = BlockPolicy.commonBlocks) {
    private val captured = android.os.SystemClock.elapsedRealtime()
    fun liveNow() = now + (android.os.SystemClock.elapsedRealtime() - captured)
    val config = s.config
    val options = config.options
    val windows = ScheduleEngine.windows(now, zone, config.rules, s.sessions, s.wakes, options.boundary)
    val active = windows.filter { now in it }
    val on = active.isNotEmpty()
    val until = ScheduleEngine.merge(windows).firstOrNull()?.let { if (on) it.last + 1 else it.first }
    val transition = listOfNotNull(
        ScheduleEngine.nextTransition(now, windows),
        s.peeking.mapNotNull { pkg -> decision(pkg).takeIf { it.peek }?.until }.minOrNull(),
        s.passes.filter { it.end > now }.minOfOrNull { it.end },
        s.pending?.let { it.requested + it.hours * 60 * MIN }?.takeIf { it > now },
        now.local(zone).toLocalDate().plusDays(1).atMinute(0, zone)
    ).minOrNull()!!
    fun decision(pkg: String, url: Boolean = false, allowPeek: Boolean = true): BlockDecision {
        val budget = if (allowPeek) (options.budgets[pkg] ?: 0) * MIN - (s.used[pkg] ?: 0) else 0
        return BlockPolicy.evaluate(now, State(pkg, windows, config.profiles, essential, s.passes, budget, url, defaultBlocks))
    }
}

interface Enforcer {
    suspend fun reconcile(frame: Frame)
}
