package org.lockdown.core.policy

import org.lockdown.core.schedule.*

object Friction {
    fun tighter(before: Rule, after: Rule): Boolean {
        if (!before.enabled) return true
        val duration = (before.end - before.start + 1440) % 1440
        val newDuration = (after.end - after.start + 1440) % 1440
        return after.enabled && before.profile == after.profile &&
            (after.days and before.days) == before.days &&
            after.start <= before.start && after.start + newDuration >= before.start + duration &&
            after.level >= before.level && after.waitMinutes >= before.waitMinutes &&
            (before.peekable || !after.peekable) && after.smart >= before.smart &&
            (after.commitAt ?: Long.MAX_VALUE) <= (before.commitAt ?: Long.MAX_VALUE)
    }

    fun required(now: Long, active: List<TimeWindow>, profiles: Map<String, Profile>): Level =
        active.maxOfOrNull { BlockPolicy.level(now, it, profiles) } ?: Level.Relaxed

    fun canPass(now: Long, zone: java.time.ZoneId, passes: List<Pass>, refill: Int, weekly: Int): Boolean {
        val start = BlockPolicy.weekStart(now, zone, refill)
        return passes.count { it.start >= start } < weekly && passes.none { now in it.start until it.end }
    }
}
