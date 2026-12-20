package org.lockdown

import android.app.Application
import androidx.room.Room
import app.cash.turbine.test
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.lockdown.core.schedule.*
import org.lockdown.data.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config as AndroidConfig

@RunWith(RobolectricTestRunner::class)
@AndroidConfig(sdk = [34], application = Application::class)
class StoreTest {
    @Test fun policyAndDigest() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(app, FocusDb::class.java).allowMainThreadQueries().build()
        try {
            val store = Store(db, app)
            val saved = store.update { it.copy(config = Config(listOf(Rule("r", "Morning")))) }
            assertEquals(saved, Store(db, app).get())
            val config = saved.config.copy(options = Options(weekly = 4))
            val pending = saved.request(config, 0, false)
            assertEquals(pending, codec.decodeFromString<Snapshot>(codec.encodeToString(pending)))
            assertEquals(saved.config, pending.applyPending(DAY, true).config)
            assertEquals(config, pending.applyPending(DAY, false).config)
            store.dao.events().test {
                assertTrue(awaitItem().isEmpty())
                store.dao.log(Event("digest", 1))
                assertEquals("digest", awaitItem().single().kind)
                store.dao.purge(2)
                assertTrue(awaitItem().isEmpty())
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            db.close()
        }
    }
}
