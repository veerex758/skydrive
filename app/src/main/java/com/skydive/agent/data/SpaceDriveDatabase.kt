package com.skydive.agent.data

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

@Entity(tableName = "task_records")
data class TaskEntity(
    @PrimaryKey val id: String,
    val encryptedRequest: String,
    val encryptedPlan: String,
    val state: String,
    val planRevision: Int,
    val approvedRevision: Int?,
    val approvedPlanHash: String?,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "local_notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val encryptedText: String,
    val createdAt: Long
)

@Entity(tableName = "secure_settings")
data class SecureSettingEntity(
    @PrimaryKey val key: String,
    val encryptedValue: String,
    val updatedAt: Long
)

@Dao
interface TaskDao {
    @Query("SELECT * FROM task_records ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM task_records WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): TaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: TaskEntity)

    @Query("DELETE FROM task_records WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM task_records")
    suspend fun deleteAll()

    // Never replay a step after process death: an approved or running task becomes uncertain.
    @Query("UPDATE task_records SET state = 'UNCERTAIN', updatedAt = :now WHERE state IN ('RUNNING', 'APPROVED')")
    suspend fun markInterruptedAsUncertain(now: Long)
}

@Dao
interface NoteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(note: NoteEntity)

    @Query("SELECT * FROM local_notes ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<NoteEntity>>

    @Query("DELETE FROM local_notes")
    suspend fun deleteAll()
}

@Dao
interface SecureSettingDao {
    @Query("SELECT * FROM secure_settings WHERE key = :key LIMIT 1")
    suspend fun find(key: String): SecureSettingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(setting: SecureSettingEntity)
}

@Database(
    entities = [TaskEntity::class, NoteEntity::class, SecureSettingEntity::class],
    version = 1,
    exportSchema = false
)
abstract class SpaceDriveDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun noteDao(): NoteDao
    abstract fun secureSettingDao(): SecureSettingDao

    companion object {
        @Volatile private var instance: SpaceDriveDatabase? = null

        fun get(context: Context): SpaceDriveDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SpaceDriveDatabase::class.java,
                    "spacedrive-private.db"
                ).build().also { instance = it }
            }
    }
}
