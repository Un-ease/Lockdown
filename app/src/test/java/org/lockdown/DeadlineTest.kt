package org.lockdown

import org.junit.Assert.*
import org.junit.Test
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*
import org.lockdown.data.*

class DeadlineTest {
    @Test fun peeksUseElapsedTimeAndStopAtBudgetOrWindowEnd() {
        val state = Snapshot(
            config = Config(options = Options(budgets = mapOf("chat" to 2, "com.android.chrome" to 5))),
            used = mapOf("chat" to MIN),
            peeking = setOf("chat", "com.android.chrome"),
            anchor = Anchor(0, 100, 1, 2 * MIN)
        )
        assertEquals(mapOf("chat" to 1234L, "com.android.chrome" to 1234L), state.peekDurations(1334, 1))
        assertEquals(mapOf("chat" to MIN, "com.android.chrome" to 2 * MIN), state.peekDurations(3 * MIN, 1))
        assertTrue(state.peekDurations(3 * MIN, 2).isEmpty())
        assertTrue(state.copy(peeking = emptySet()).peekDurations(3 * MIN, 1).isEmpty())
    }

    @Test fun manualClockCannotShortenSlowExitOrCoolingPeriod() {
        val state = Snapshot(
            pending = Pending(Config(), 0, 24),
            removal = 0,
            cooldown = 0,
            deadlineClock = Anchor(0, 100, 9, 0)
        )
        for (jump in listOf(-DAY, 10 * DAY)) {
            val adjusted = state.alignDeadlines(jump + MIN, 100 + MIN, 9)
            assertEquals(jump, adjusted.removal)
            assertEquals(jump, adjusted.cooldown)
            assertNotNull(adjusted.applyPending(jump + DAY - 1, false).pending)
            assertNull(adjusted.applyPending(jump + DAY, false).pending)
        }
        assertEquals(state, state.alignDeadlines(DAY, 1, 10))
    }

    @Test fun delayedChangesCannotBeQueuedInBlock() {
        val initial = Snapshot()
        val weaker = initial.config.copy(options = Options(weekly = 5))
        assertThrows(IllegalArgumentException::class.java) { initial.request(weaker, 0, true) }
        val waiting = initial.request(weaker, 0, false)
        assertNull(waiting.request(Config(options = Options(weekly = 1)), MIN, false).pending)
    }

    @Test fun profileInheritanceCannotBypassActiveLock() {
        val old = Config(profiles = mapOf("Default" to Profile(false, mapOf("com.android.chrome" to true)), "Work" to Profile(false)))
        val inherited = old.copy(profiles = old.profiles + ("Work" to Profile()))
        assertFalse(inherited.tighter(old))
        assertTrue(old.tighter(inherited))
    }

    @Test fun removingAnExplicitBlockWeakensProtection() {
        val strict = Config(profiles = mapOf("Default" to Profile(false, mapOf("mail" to false))))
        assertFalse(Config().tighter(strict))
        assertTrue(strict.tighter(Config()))
    }

    @Test fun overlapRespectsStrictestPeekPolicy() {
        val first = TimeWindow(0, MIN, Rule("a", "A", peekable = true))
        val second = TimeWindow(10, MIN, Rule("b", "B"))
        val state = State("com.instagram.android", listOf(first, second), remainingPeek = MIN)
        assertTrue(BlockPolicy.evaluate(0, state).peek)
        assertTrue(BlockPolicy.evaluate(10, state).blocked)
        assertFalse(BlockPolicy.evaluate(MIN, state).blocked)
    }
}
