package org.lockdown

import android.app.Application
import android.content.Context
import android.provider.Settings
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.lockdown.core.schedule.*
import org.lockdown.data.Config
import org.lockdown.data.Snapshot
import org.lockdown.enforce.Frame
import org.lockdown.service.*
import org.lockdown.ui.remaining
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config as Robo

@RunWith(RobolectricTestRunner::class)
@Robo(sdk = [35], application = Application::class)
class TimeTextTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneOffset.UTC
    private val now = LocalDate.of(2026, 12, 21).atMinute(600, zone)

    private fun use24(on: Boolean) = Settings.System.putString(c.contentResolver, Settings.System.TIME_12_24, if (on) "24" else "12")

    @Test fun clockFollowsThePhone() {
        use24(true)
        assertEquals("17:05", c.clock(1025))
        use24(false)
        // Newer locale data puts a narrow no-break space before AM and PM.
        assertTrue(c.clock(1025).matches(Regex("5:05\\sPM|5:05\u202fPM")))
    }

    @Test fun momentNamesTheDayOnlyWhenNeeded() {
        use24(true)
        assertEquals("11:00", c.moment(now + 60 * MIN, now, zone))
        assertEquals("tomorrow 10:00", c.moment(now + DAY, now, zone))
        assertEquals("Thu 10:00", c.moment(now + 3 * DAY, now, zone))
        assertEquals("Mon, Dec 28, 10:00", c.moment(now + 7 * DAY, now, zone))
        assertEquals("Sun, Dec 20, 10:00", c.moment(now - DAY, now, zone))
    }

    @Test fun pomodoroBreakIsNotFreeTime() {
        use24(true)
        val s = Snapshot(Config(), sessions = listOf(Session(now - 26 * MIN, 25, 5, 2)))
        val f = Frame(s, now, zone, emptySet())
        assertTrue(f.resting)
        assertEquals("Break until 10:04", c.status(f))
    }

    @Test fun countdownDropsEmptyHours() {
        assertEquals("14:44", remaining(14 * MIN + 44_000))
        assertEquals("6:14:40", remaining(374 * MIN + 40_000))
        assertEquals("00:00", remaining(-5))
    }
}
