package org.lockdown

import java.time.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*

class EngineTest {
    private val utc = ZoneOffset.UTC
    private val monday = LocalDate.of(2026, 1, 5)
    private val t = monday.atMinute(0, utc)
    private val base = Rule("a", "A")
    private val policy = BlockPolicy(Clock.fixed(Instant.ofEpochMilli(t), utc))
    private fun windows(vararg rules: Rule) = ScheduleEngine.windows(t, utc, rules.toList())

    @Test fun overnightSunday() {
        val w = windows(base.copy(days = 64, start = 1380, end = 45))
        assertTrue(t in w.first())
        assertEquals(t + 45 * MIN, ScheduleEngine.nextTransition(t, w))
        assertFalse(t + 45 * MIN in w.first())
        assertEquals(t + 7 * DAY - 60 * MIN, ScheduleEngine.nextTransition(t + 45 * MIN, w))
    }

    @Test fun dst() {
        val zone = ZoneId.of("America/New_York")
        for ((date, hours) in mapOf("2026-03-08" to 3, "2026-11-01" to 5)) {
            val now = LocalDate.parse(date).atMinute(0, zone)
            val w = ScheduleEngine.windows(now, zone, listOf(base.copy(end = 240))).first()
            assertEquals(hours * 60 * MIN, w.end - w.start)
        }
    }

    @Test fun smart() {
        val r = base.copy(smart = 90)
        fun end(wake: Int) = ScheduleEngine.windows(
            t,
            utc,
            listOf(r),
            wakes = mapOf(monday.toString() to t + wake * MIN)
        ).first { it.start == t }.end
        assertEquals(t + 540 * MIN, end(245))
        assertEquals(t + 620 * MIN, end(530))
        assertEquals(monday.minusDays(1), dayOf(t + 239 * MIN, utc, 240))
        assertEquals(monday, dayOf(t + 240 * MIN, utc, 240))
        assertEquals(t + DAY + 240 * MIN, windows(r).first { it.start == t }.end)
    }

    @Test fun mergedAndProfiles() {
        val w = windows(base, base.copy(start = 500, end = 610, profile = "B"))
        val s = State("com.android.chrome", w)
        assertEquals(t + 610 * MIN, policy.evaluate(s).until)
        val profiles = mapOf("Default" to Profile(overrides = mapOf("com.android.chrome" to true)), "B" to Profile(false))
        assertFalse(policy.evaluate(s.copy(profiles = profiles)).blocked)
        assertTrue(BlockPolicy.evaluate(t + 510 * MIN, s.copy(profiles = profiles)).blocked)
        assertFalse(policy.evaluate(s.copy(essential = setOf("com.android.chrome"))).blocked)
        assertFalse(policy.evaluate(s.copy(pkg = "new")).blocked)
        assertTrue(BlockPolicy.allowed("com.android.chrome", "B", profiles + ("B" to Profile())))
    }

    @Test fun passesPeeks() {
        val s = State("com.android.chrome", windows(base.copy(peekable = true)))
        val pass = Pass("com.android.chrome", t, t + MIN, "need")
        assertTrue(policy.evaluate(s).blocked)
        assertTrue(policy.evaluate(s.copy(remainingPeek = 1)).peek)
        assertFalse(policy.evaluate(s.copy(passes = listOf(pass))).blocked)
        assertTrue(BlockPolicy.evaluate(t + MIN, s.copy(passes = listOf(pass))).blocked)
        assertFalse(policy.evaluate(s.copy(passes = listOf(pass.copy(pkg = null)))).blocked)
        assertTrue(policy.evaluate(s.copy(passes = listOf(pass.copy(pkg = "y")))).blocked)
        assertEquals(t - DAY, BlockPolicy.weekStart(t, utc, 7))
        assertFalse(policy.evaluate(s.copy(domainAllowed = true)).blocked)
    }

    @Test fun pomodoroAndCommit() {
        val s = Session(t, 25, 5, 4, true)
        val w = ScheduleEngine.windows(t, utc, emptyList(), listOf(s))
        assertEquals(t + 115 * MIN, s.end)
        assertTrue(w.none { t + 25 * MIN in it })
        assertEquals(Level.Locked, BlockPolicy.level(t, w.first(), emptyMap()))
        assertEquals(Level.Locked, BlockPolicy.level(t, windows(base.copy(commitAt = t)).first(), emptyMap()))
    }

    @Test fun delayAndClock() {
        assertFalse(BlockPolicy.ready(t + DAY, t, 24, true))
        assertTrue(BlockPolicy.ready(t + DAY, t, 24, false))
        assertFalse(BlockPolicy.ready(t + DAY - 1, t, 24, false))
        val anchor = Anchor(t, 10, 1, t + DAY)
        for (offset in listOf(-DAY, DAY)) assertEquals(t + 90, anchor.effective(t + offset, 100, 1))
        assertEquals(t + DAY, anchor.effective(t + DAY, 100, 2))
    }

    @Test fun randomMinuteOracle() {
        val rng = Random(417)
        repeat(60) {
            val rules = List(8) { i ->
                val start = rng.nextInt(1440)
                base.copy(
                    id = i.toString(),
                    days = rng.nextInt(1, 128),
                    start = start,
                    end = (start + rng.nextInt(1, 1440)) % 1440,
                    enabled = rng.nextBoolean()
                )
            }
            val intervals = ScheduleEngine.merge(ScheduleEngine.windows(t, utc, rules))
            for (minute in 0 until 10080) {
                val expected = rules.any { r ->
                    val elapsed = (minute % 1440 - r.start + 1440) % 1440
                    val day = ((minute - elapsed + 10080) / 1440) % 7
                    r.enabled && r.days and (1 shl day) != 0 && elapsed < (r.end - r.start + 1440) % 1440
                }
                assertEquals(expected, intervals.any { t + minute * MIN in it })
            }
        }
    }
}
