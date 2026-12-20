package org.lockdown

import android.app.Application
import androidx.room.Room
import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import org.lockdown.data.*
import org.lockdown.enforce.*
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
            Assert.assertTrue(first.focus(25).decision("social").blocked)
            Assert.assertTrue(coordinator().reconcile().on)
            first.pass("social", "Urgent")
            val f = coordinator().reconcile()
            Assert.assertFalse(f.decision("social").blocked)
            Assert.assertTrue(f.decision("another").blocked)
            Assert.assertFalse(f.decision(app.packageName).blocked)
        } finally {
            db.close()
        }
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
