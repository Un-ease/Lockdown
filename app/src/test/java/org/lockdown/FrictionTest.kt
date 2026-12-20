package org.lockdown

import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test
import org.lockdown.core.policy.*
import org.lockdown.core.schedule.*

class FrictionTest {
    @Test fun restrictions() {
        val r = Rule("id", "Night", start = 1200, end = 120)
        assertTrue(Friction.tighter(r, r.copy(start = 1100, end = 180)))
        assertFalse(Friction.tighter(r, r.copy(end = 1320)))
        assertFalse(Friction.tighter(r, r.copy(peekable = true)))
        assertEquals(
            Level.Challenge,
            Friction.required(
                0,
                listOf(TimeWindow(0, 1, r)),
                mapOf("Default" to Profile(level = Level.Challenge))
            )
        )
    }

    @Test fun weeklyLimit() {
        val used = listOf(Pass(null, 0, MIN, "needed"))
        assertFalse(Friction.canPass(0, ZoneOffset.UTC, used, 1, 2))
        assertFalse(Friction.canPass(MIN, ZoneOffset.UTC, used, 1, 1))
        assertTrue(Friction.canPass(7 * DAY, ZoneOffset.UTC, used, 1, 1))
    }
}
