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

@Entity(
    tableName = "agent_memories",
    indices = [Index(value = ["updatedAt"])]
)
data class AgentMemoryEntity(
    @PrimaryKey val id: String,
    val category: String,
    val encryptedTitle: String,
    val encryptedContent: String,
    val createdAt: Long,
    val updatedAt: Long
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

@Entity(
    tableName = "sync_metadata",
    indices = [Index(value = ["entityType", "entityId"], unique = true)]
)
data class SyncMetadataEntity(
    @PrimaryKey val entityKey: String,
    val entityType: String,
    val entityId: String,
    val serverVersion: Long,
    val lastSyncedHash: String?,
    val dirty: Boolean,
    val deleted: Boolean,
    val updatedAt: Long
)

@Dao
interface SyncMetadataDao {
    @Query("SELECT * FROM sync_metadata WHERE dirty = 1 ORDER BY updatedAt ASC")
    suspend fun findDirty(): List<SyncMetadataEntity>

    @Query("SELECT * FROM sync_metadata ORDER BY updatedAt DESC")
    suspend fun findAll(): List<SyncMetadataEntity>

    @Query("SELECT * FROM sync_metadata WHERE entityKey = :entityKey LIMIT 1")
    suspend fun find(entityKey: String): SyncMetadataEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(metadata: SyncMetadataEntity)

    @Query("DELETE FROM sync_metadata")
    suspend fun deleteAll()
}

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

    @Query("SELECT * FROM task_records")
    suspend fun findAllForSync(): List<TaskEntity>

    @Query("SELECT * FROM task_records ORDER BY updatedAt DESC LIMIT 100")
    suspend fun findRecentForMemory(): List<TaskEntity>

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

    @Query("SELECT * FROM local_notes WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): NoteEntity?

    @Query("SELECT * FROM local_notes")
    suspend fun findAllForSync(): List<NoteEntity>

    @Query("SELECT * FROM local_notes ORDER BY createdAt DESC LIMIT 100")
    suspend fun findRecentForMemory(): List<NoteEntity>

    @Query("DELETE FROM local_notes WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM local_notes ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<NoteEntity>>

    @Query("DELETE FROM local_notes")
    suspend fun deleteAll()
}

@Dao
interface AgentMemoryDao {
    @Query("SELECT * FROM agent_memories ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<AgentMemoryEntity>>

    @Query("SELECT * FROM agent_memories WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): AgentMemoryEntity?

    @Query("SELECT * FROM agent_memories ORDER BY updatedAt DESC LIMIT 100")
    suspend fun findRecentForMemory(): List<AgentMemoryEntity>

    @Query("SELECT * FROM agent_memories ORDER BY updatedAt DESC")
    suspend fun findAllForBackup(): List<AgentMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(memory: AgentMemoryEntity)

    @Query("DELETE FROM agent_memories WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM agent_memories")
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
        AuditEventEntity::class,
        SyncMetadataEntity::class,
        AgentMemoryEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class SpaceDriveDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun noteDao(): NoteDao
    abstract fun secureSettingDao(): SecureSettingDao
    abstract fun auditDao(): AuditDao
    abstract fun syncMetadataDao(): SyncMetadataDao
    abstract fun agentMemoryDao(): AgentMemoryDao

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

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS sync_metadata (
                        entityKey TEXT NOT NULL PRIMARY KEY,
                        entityType TEXT NOT NULL,
                        entityId TEXT NOT NULL,
                        serverVersion INTEGER NOT NULL,
                        lastSyncedHash TEXT,
                        dirty INTEGER NOT NULL,
                        deleted INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_sync_metadata_entityType_entityId " +
                        "ON sync_metadata(entityType, entityId)"
                )
                database.execSQL(
                    """
                    INSERT OR IGNORE INTO sync_metadata(
                        entityKey, entityType, entityId, serverVersion,
                        lastSyncedHash, dirty, deleted, updatedAt
                    )
                    SELECT 'task:' || id, 'task', id, 0, NULL, 1, 0, updatedAt
                    FROM task_records
                    """.trimIndent()
                )
                database.execSQL(
                    """
                    INSERT OR IGNORE INTO sync_metadata(
                        entityKey, entityType, entityId, serverVersion,
                        lastSyncedHash, dirty, deleted, updatedAt
                    )
                    SELECT 'note:' || id, 'note', id, 0, NULL, 1, 0, createdAt
                    FROM local_notes
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS agent_memories (
                        id TEXT NOT NULL PRIMARY KEY,
                        category TEXT NOT NULL,
                        encryptedTitle TEXT NOT NULL,
                        encryptedContent TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_agent_memories_updatedAt ON agent_memories(updatedAt)"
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
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build().also { instance = it }
            }
    }
}
