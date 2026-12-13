package dev.openollee.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "activity_samples")
data class ActivitySampleEntity(
    @PrimaryKey val startEpochSec: Long,
    val endEpochSec: Long,
    val steps: Int,
    val typeFlags: Long = 0L,
    val syncedToHealthConnect: Boolean = false,
)

@Entity(tableName = "timer_presets")
data class TimerPresetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val quickTimerSeconds: Int,
    /** Comma-separated 10 durations in seconds. */
    val slotDurationsCsv: String,
    /** Pipe-separated 10 phone-side labels. */
    val slotLabelsPipe: String,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    fun durations(): List<Int> {
        val parsed = slotDurationsCsv.split(",").mapNotNull { it.trim().toIntOrNull() }
        return List(10) { idx -> parsed.getOrElse(idx) { 0 } }
    }

    fun labels(): List<String> {
        val parsed = slotLabelsPipe.split("|")
        return List(10) { idx -> parsed.getOrElse(idx) { "" } }
    }
}

@Entity(tableName = "local_notes")
data class LocalNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val content: String,
    val category: String = "Databank",
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Dao
interface ActivityDao {
    @Query("SELECT * FROM activity_samples ORDER BY startEpochSec DESC")
    fun observeAll(): Flow<List<ActivitySampleEntity>>

    @Query("SELECT * FROM activity_samples WHERE startEpochSec >= :sinceEpochSec ORDER BY startEpochSec ASC")
    fun observeSince(sinceEpochSec: Long): Flow<List<ActivitySampleEntity>>

    @Query("SELECT * FROM activity_samples ORDER BY startEpochSec DESC")
    suspend fun getAll(): List<ActivitySampleEntity>

    @Query("SELECT * FROM activity_samples WHERE syncedToHealthConnect = 0 AND steps > 0 ORDER BY startEpochSec ASC")
    suspend fun getUnsyncedForHealthConnect(): List<ActivitySampleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(samples: List<ActivitySampleEntity>)

    @Query("UPDATE activity_samples SET syncedToHealthConnect = 1 WHERE startEpochSec IN (:ids)")
    suspend fun markSyncedToHealthConnect(ids: List<Long>)

    @Query("DELETE FROM activity_samples")
    suspend fun clearAll()
}

@Dao
interface TimerPresetDao {
    @Query("SELECT * FROM timer_presets ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<TimerPresetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(preset: TimerPresetEntity): Long

    @Query("DELETE FROM timer_presets WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface LocalNoteDao {
    @Query("SELECT * FROM local_notes ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<LocalNoteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(note: LocalNoteEntity): Long

    @Query("DELETE FROM local_notes WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Database(
    entities = [
        ActivitySampleEntity::class,
        TimerPresetEntity::class,
        LocalNoteEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun activityDao(): ActivityDao
    abstract fun timerPresetDao(): TimerPresetDao
    abstract fun localNoteDao(): LocalNoteDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "openollee.db",
                ).build().also { instance = it }
            }
    }
}
