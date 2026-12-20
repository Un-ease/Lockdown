package org.lockdown.core.policy

import java.time.*
import kotlinx.serialization.Serializable
import org.lockdown.core.schedule.*

@Serializable
data class Profile(
    val inherit: Boolean = true,
    val overrides: Map<String, Boolean> = emptyMap(),
    val level: Level = Level.Relaxed,
)

@Serializable
data class Pass(val pkg: String?, val start: Long, val end: Long, val reason: String)

@Serializable
data class Anchor(val wall: Long, val elapsed: Long, val boot: Int, val until: Long) {
    fun effective(wallNow: Long, uptime: Long, bootNow: Int): Long {
        if (boot != bootNow || uptime < elapsed || wall >= until) return wallNow
        val expected = wall + uptime - elapsed
        return if (expected < until && kotlin.math.abs(expected - wallNow) > 2000) expected else wallNow
    }
}

data class State(
    val pkg: String,
    val windows: List<TimeWindow>,
    val profiles: Map<String, Profile> = emptyMap(),
    val essential: Set<String> = emptySet(),
    val passes: List<Pass> = emptyList(),
    val remainingPeek: Long = 0,
    val domainAllowed: Boolean = false,
)

data class BlockDecision(val blocked: Boolean, val until: Long? = null, val peek: Boolean = false)

class BlockPolicy(private val clock: Clock) {
    fun evaluate(state: State) = evaluate(clock.millis(), state)

    companion object {
        fun allowed(pkg: String, name: String, profiles: Map<String, Profile>): Boolean {
            val p = profiles[name] ?: return false
            return p.overrides[pkg] ?: (p.inherit && profiles["Default"]?.overrides?.get(pkg) == true)
        }

        fun evaluate(now: Long, state: State): BlockDecision {
            val pkg = state.pkg
            val free = BlockDecision(false)
            if (pkg in state.essential || state.domainAllowed) return free
            val denied = state.windows.filter { !allowed(pkg, it.rule.profile, state.profiles) }
            val active = denied.filter { now in it }
            if (active.isEmpty()) return free
            val pass = state.passes.filter { (it.pkg == null || it.pkg == pkg) && now in it.start until it.end }
                .maxOfOrNull { it.end }
            if (pass != null) return BlockDecision(false, pass)
            if (state.remainingPeek > 0 && active.all { it.rule.peekable }) {
                return BlockDecision(false, now + state.remainingPeek, true)
            }
            return BlockDecision(true, ScheduleEngine.merge(denied).first { now in it }.last + 1)
        }

        fun level(now: Long, w: TimeWindow, profiles: Map<String, Profile>) =
            if (w.rule.commitAt?.let { now >= it } == true) Level.Locked
            else maxOf(w.rule.level, profiles[w.rule.profile]?.level ?: Level.Relaxed)

        fun ready(now: Long, requested: Long, delay: Int, active: Boolean) =
            !active && now >= requested + delay.coerceIn(0, 168) * 60 * MIN

        fun weekStart(now: Long, zone: ZoneId, refill: Int): Long {
            val day = now.local(zone).toLocalDate()
            return day.minusDays(((day.dayOfWeek.value - refill + 7) % 7).toLong()).atMinute(0, zone)
        }
    }
}
