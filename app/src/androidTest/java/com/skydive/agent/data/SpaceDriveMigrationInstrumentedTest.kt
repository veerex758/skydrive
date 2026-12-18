package com.skydive.agent.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpaceDriveMigrationInstrumentedTest {
    @Test
    fun versionOneDatabaseMigratesToCurrentSchemaWithoutLosingLocalRows() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val databaseName = "spacedrive-migration-" + UUID.randomUUID() + ".db"
        val databaseFile = context.getDatabasePath(databaseName)
        databaseFile.parentFile?.mkdirs()

        val legacy = SQLiteDatabase.openOrCreateDatabase(databaseFile, null)
        legacy.execSQL(
            """CREATE TABLE task_records (
                id TEXT NOT NULL PRIMARY KEY,
                encryptedRequest TEXT NOT NULL,
                encryptedPlan TEXT NOT NULL,
                state TEXT NOT NULL,
                planRevision INTEGER NOT NULL,
                approvedRevision INTEGER,
                approvedPlanHash TEXT,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE local_notes (
                id TEXT NOT NULL PRIMARY KEY,
                encryptedText TEXT NOT NULL,
                createdAt INTEGER NOT NULL
            )"""
        )
        legacy.execSQL(
            """CREATE TABLE secure_settings (
                key TEXT NOT NULL PRIMARY KEY,
                encryptedValue TEXT NOT NULL,
                updatedAt INTEGER NOT NULL
            )"""
        )
        legacy.insertOrThrow("task_records", null, ContentValues().apply {
            put("id", "legacy-task-1")
            put("encryptedRequest", "legacy-encrypted-request")
            put("encryptedPlan", "legacy-encrypted-plan")
            put("state", "NEEDS_REVIEW")
            put("planRevision", 1)
            putNull("approvedRevision")
            putNull("approvedPlanHash")
            put("createdAt", 100L)
            put("updatedAt", 200L)
        })
        legacy.insertOrThrow("local_notes", null, ContentValues().apply {
            put("id", "legacy-note-1")
            put("encryptedText", "legacy-encrypted-note")
            put("createdAt", 150L)
        })
        legacy.insertOrThrow("secure_settings", null, ContentValues().apply {
            put("key", "dark_theme")
            put("encryptedValue", "legacy-encrypted-setting")
            put("updatedAt", 175L)
        })
        legacy.version = 1
        legacy.close()

        try {
            val migrated = Room.databaseBuilder(
                context,
                SpaceDriveDatabase::class.java,
                databaseName
            )
                .addMigrations(
                    SpaceDriveDatabase.MIGRATION_1_2,
                    SpaceDriveDatabase.MIGRATION_2_3,
                    SpaceDriveDatabase.MIGRATION_3_4
                )
                .build()

            try {
                val openDatabase = migrated.openHelper.writableDatabase
                assertEquals(4, openDatabase.version)
                assertEquals(1, migrated.taskDao().findAllForSync().size)
                assertEquals("legacy-task-1", migrated.taskDao().findById("legacy-task-1")?.id)
                assertEquals("legacy-note-1", migrated.noteDao().findAllForSync().single().id)
                assertEquals("legacy-encrypted-setting", migrated.secureSettingDao().find("dark_theme")?.encryptedValue)
                assertEquals(2, migrated.syncMetadataDao().findAll().size)
                assertTrue(tableExists(openDatabase, "audit_events"))
                assertTrue(tableExists(openDatabase, "agent_memories"))
                assertTrue(tableExists(openDatabase, "sync_metadata"))
                val legacySync = migrated.syncMetadataDao().find("task:legacy-task-1")
                assertEquals("task", legacySync?.entityType)
                assertEquals("legacy-task-1", legacySync?.entityId)
                assertTrue(legacySync?.dirty == true)
            } finally {
                migrated.close()
            }
        } finally {
            SQLiteDatabase.deleteDatabase(databaseFile)
            File(databaseFile.path + "-wal").delete()
            File(databaseFile.path + "-shm").delete()
        }
    }

    private fun tableExists(database: androidx.sqlite.db.SupportSQLiteDatabase, tableName: String): Boolean =
        database.query(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(tableName)
        ).use { it.moveToFirst() }
}
