package com.skydive.agent.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.Index
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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

@Entity(
    tableName = "audit_events",
    indices = [Index(value = ["createdAt"])]
)
data class AuditEventEntity(
    @PrimaryKey val id: String,
    val taskId: String?,
    val eventType: String,
    val encryptedDetails: String,
    val createdAt: Long
)

@Dao
interface AuditDao {
    @Insert
    suspend fun insert(event: AuditEventEntity)

    @Query("SELECT * FROM audit_events ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<AuditEventEntity>>

    @Query("DELETE FROM audit_events")
    suspend fun deleteAll()
}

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
    suspend fun markInterruptedAsUncertain(now: Long): Int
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
    entities = [
        TaskEntity::class,
        NoteEntity::class,
        SecureSettingEntity::class,
        AuditEventEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class SpaceDriveDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun noteDao(): NoteDao
    abstract fun secureSettingDao(): SecureSettingDao
    abstract fun auditDao(): AuditDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS audit_events (
                        id TEXT NOT NULL PRIMARY KEY,
                        taskId TEXT,
                        eventType TEXT NOT NULL,
                        encryptedDetails TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_audit_events_createdAt ON audit_events(createdAt)"
                )
            }
        }

        @Volatile private var instance: SpaceDriveDatabase? = null

        fun get(context: Context): SpaceDriveDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SpaceDriveDatabase::class.java,
                    "spacedrive-private.db"
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}
