package org.lockdown.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Entity
data class PolicyRecord(@PrimaryKey val id: Int = 1, val payload: String)

@Entity(indices = [Index("time"), Index("kind")])
data class Event(
    val kind: String,
    val time: Long,
    val pkg: String = "",
    val detail: String = "",
    val duration: Long = 0,
    @PrimaryKey(autoGenerate = true) val id: Long = 0
)

@Dao
interface Records {
    @Query("SELECT * FROM PolicyRecord WHERE id=1")
    suspend fun policy(): PolicyRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(row: PolicyRecord)

    @Insert suspend fun log(event: Event)

    @Query("SELECT * FROM Event ORDER BY time DESC")
    fun events(): Flow<List<Event>>

    @Query("SELECT * FROM Event WHERE kind = :kind ORDER BY time DESC")
    fun byKind(kind: String): Flow<List<Event>>

    @Query("SELECT * FROM Event WHERE kind='session' OR (time >= :start AND kind != 'digest') ORDER BY time DESC")
    fun insights(start: Long): Flow<List<Event>>

    @Query("SELECT COUNT(*) FROM Event WHERE kind='block' AND time >= :start AND time < :end")
    suspend fun attempts(start: Long, end: Long): Int

    @Query("DELETE FROM Event WHERE kind='digest' AND time < :before")
    suspend fun purge(before: Long)
}

@Database(entities = [PolicyRecord::class, Event::class], version = 1, exportSchema = false)
abstract class FocusDb : RoomDatabase() {
    abstract fun records(): Records
}

private val Context.preferences by preferencesDataStore("appearance")
val codec = Json { encodeDefaults = true }

@Singleton
class Store @Inject constructor(private val db: FocusDb, @param:ApplicationContext private val context: Context) {
    private val mutex = Mutex()
    private val mutable = MutableStateFlow<Snapshot?>(null)
    val state = mutable.asStateFlow()
    val dao = db.records()
    private val theme = stringPreferencesKey("theme")
    private val haptics = booleanPreferencesKey("haptics")
    val appearance = context.preferences.data.map { (it[theme] ?: "System") to (it[haptics] ?: true) }

    suspend fun appearance(mode: String, buzz: Boolean) {
        context.preferences.edit {
            it[theme] = mode
            it[haptics] = buzz
        }
    }

    private val portable get() = context.getSharedPreferences("portable", Context.MODE_PRIVATE)

    fun restoreConfig(): Config? = portable.getString("config", null)?.let {
        runCatching { codec.decodeFromString<Config>(it) }.getOrNull()
    }

    fun backup(config: Config) {
        val safe = config.copy(options = config.options.copy(contact = "", friend = ""))
        val text = codec.encodeToString(safe)
        if (portable.getString("config", null) != text) portable.edit().putString("config", text).apply()
    }

    suspend fun get() = state.value ?: update { it }

    suspend fun update(transform: (Snapshot) -> Snapshot): Snapshot = mutex.withLock {
        val before = state.value ?: dao.policy()?.let { codec.decodeFromString<Snapshot>(it.payload) } ?: Snapshot()
        val next = transform(before)
        if (next != before) dao.save(PolicyRecord(payload = codec.encodeToString(next)))
        mutable.value = next
        next
    }
}
