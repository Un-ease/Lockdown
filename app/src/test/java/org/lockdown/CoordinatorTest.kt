package org.lockdown

import android.app.AlarmManager
import android.app.Application
import androidx.room.Room
import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import org.lockdown.core.schedule.MIN
import org.lockdown.core.schedule.Rule
import org.lockdown.data.*
import org.lockdown.enforce.*
import org.lockdown.enforce.Frame
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CoordinatorTest {
    @Test fun reconstructAndPass() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(app, FocusDb::class.java).allowMainThreadQueries().build()
        try {
            val clock = Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC)
            fun coordinator(): EnforcementCoordinator {
                val store = Store(db, app)
                return EnforcementCoordinator(app, store, clock, DeviceOwnerEnforcer(app, store), AccessibilityEnforcer())
            }
            val first = coordinator()
            Assert.assertTrue(first.focus(25).decision("com.instagram.android").blocked)
            val alarms = Shadows.shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
            val maintenance = alarms.single { it.getType() == AlarmManager.ELAPSED_REALTIME }
            val boundary = alarms.single { it.getType() == AlarmManager.ELAPSED_REALTIME_WAKEUP }
            Assert.assertEquals(10 * MIN, boundary.triggerAtMs - maintenance.triggerAtMs)
            Assert.assertTrue(coordinator().reconcile().on)
            first.pass("com.instagram.android", "Urgent")
            val f = coordinator().reconcile()
            Assert.assertFalse(f.decision("com.instagram.android").blocked)
            Assert.assertTrue(f.decision("com.android.chrome").blocked)
            Assert.assertFalse(f.decision(app.packageName).blocked)
            Assert.assertFalse(f.decision("com.google.android.gms").blocked)
            Assert.assertFalse(f.decision("com.google.android.calendar").blocked)
            Assert.assertFalse(f.decision("com.bank.app").blocked)
            Assert.assertTrue(f.decision("com.zhiliaoapp.musically").blocked)
            Assert.assertTrue(f.decision("com.google.android.youtube").blocked)
        } finally {
            db.close()
        }
    }

    @Test fun onlyForegroundPeeksArmAnEarlyTransition() {
        val start = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        val rule = Rule("morning", "Morning", peekable = true)
        val config = org.lockdown.data.Config(rules = listOf(rule), options = Options(budgets = mapOf("com.reddit.frontpage" to 10)))
        val s = Snapshot(config = config, used = mapOf("com.reddit.frontpage" to 7 * MIN))
        fun frame(state: Snapshot) = Frame(state, start, ZoneOffset.UTC, emptySet())
        Assert.assertEquals(start + 540 * MIN, frame(s).transition)
        val peeking = s.copy(peeking = setOf("com.reddit.frontpage"))
        Assert.assertEquals(start + 3 * MIN, frame(peeking).transition)
        val spent = frame(peeking.copy(used = mapOf("com.reddit.frontpage" to 10 * MIN)))
        Assert.assertTrue(spent.decision("com.reddit.frontpage").blocked)
        Assert.assertEquals(start + 540 * MIN, spent.transition)
    }

    @Test fun browserHost() {
        val soft = AccessibilityEnforcer()
        val allow = setOf("example.org")
        Assert.assertTrue(soft.domainAllowed("https://docs.example.org/path", allow))
        Assert.assertFalse(soft.domainAllowed("https://example.org.invalid", allow))
        Assert.assertFalse(soft.domainAllowed("https://example.org@invalid.test", allow))
        Assert.assertFalse(soft.domainAllowed(null, allow))
    }
}
