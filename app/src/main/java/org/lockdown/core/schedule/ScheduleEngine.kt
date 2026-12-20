package org.lockdown.core.schedule

import java.time.*
import kotlinx.serialization.Serializable

const val MIN = 60_000L
const val DAY = 1440 * MIN

enum class Level { Relaxed, Cooldown, Challenge, Locked }

@Serializable
data class Rule(
    val id: String,
    val name: String,
    val days: Int = 127,
    val start: Int = 0,
    val end: Int = 540,
    val profile: String = "Default",
    val enabled: Boolean = true,
    val smart: Int = 0,
    val level: Level = Level.Relaxed,
    val waitMinutes: Int = 10,
    val peekable: Boolean = false,
    val commitAt: Long? = null
) {
    init {
        require(start in 0..1439 && end in 0..1439 && start != end)
        require(days in 1..127 && smart in 0..720 && waitMinutes in 1..1440)
        require(name.isNotBlank() && id.isNotBlank())
    }
}

@Serializable
data class Session(val start: Long, val work: Int, val rest: Int = 0, val cycles: Int = 1, val locked: Boolean = false) {
    init {
        require(work in 1..1440 && rest in 0..120 && cycles in 1..24)
    }
    val end get() = start + ((work + rest) * cycles - rest) * MIN
}

data class TimeWindow(val start: Long, val end: Long, val rule: Rule) {
    operator fun contains(t: Long) = t >= start && t < end
}

fun Long.local(zone: ZoneId) = Instant.ofEpochMilli(this).atZone(zone)
fun LocalDate.atMinute(minute: Int, zone: ZoneId) = atStartOfDay().plusMinutes(minute.toLong()).atZone(zone).toInstant().toEpochMilli()

fun dayOf(t: Long, zone: ZoneId, boundary: Int): LocalDate {
    val date = t.local(zone).toLocalDate()
    return if (t < date.atMinute(boundary, zone)) date.minusDays(1) else date
}

object ScheduleEngine {
    fun windows(
        now: Long,
        zone: ZoneId,
        rules: List<Rule>,
        sessions: List<Session> = emptyList(),
        wakes: Map<String, Long> = emptyMap(),
        boundary: Int = 240
    ): List<TimeWindow> = buildList {
        val today = now.local(zone).toLocalDate()
        for (offset in -3L..8L) {
            val date = today.plusDays(offset)
            for (rule in rules) {
                if (!rule.enabled || rule.days and (1 shl (date.dayOfWeek.value - 1)) == 0) continue
                val start = date.atMinute(rule.start, zone)
                val last = if (rule.end < rule.start) date.plusDays(1) else date
                var end = last.atMinute(rule.end, zone)
                if (rule.smart > 0) {
                    val day = dayOf(end, zone, boundary)
                    // A future preview assumes the fixed end until a wake is observed.
                    val wake = wakes[day.toString()]
                    if (wake != null) {
                        end = maxOf(end, wake + rule.smart * MIN)
                    } else if (now >= start) {
                        end = maxOf(end, day.plusDays(1).atMinute(boundary, zone))
                    }
                }
                if (end > start && end > now) add(TimeWindow(start, end, rule))
            }
        }
        for (s in sessions) {
            repeat(s.cycles) { i ->
                val start = s.start + i * (s.work + s.rest) * MIN
                val end = start + s.work * MIN
                if (end > now) {
                    add(
                        TimeWindow(
                            start,
                            end,
                            Rule(
                                "focus:${s.start}",
                                "Focus",
                                level = if (s.locked) Level.Locked else Level.Relaxed
                            )
                        )
                    )
                }
            }
        }
    }.sortedBy { it.start }

    fun merge(windows: List<TimeWindow>): List<LongRange> {
        val result = mutableListOf<LongRange>()
        for (w in windows.sortedBy { it.start }) {
            val prev = result.lastOrNull()
            if (prev != null && prev.last + 1 >= w.start) {
                result[result.lastIndex] = prev.first until maxOf(prev.last + 1, w.end)
            } else {
                result.add(w.start until w.end)
            }
        }
        return result
    }

    fun nextTransition(now: Long, windows: List<TimeWindow>) = windows.flatMap { listOf(it.start, it.end) }.filter { it > now }.minOrNull()
}
