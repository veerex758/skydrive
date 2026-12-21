package com.skydive.agent.core

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skydive.agent.data.KeystoreVault
import com.skydive.agent.data.SpaceDriveDatabase
import com.skydive.agent.files.PrivateBackupCrypto
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDataBackupSeparateInstallationInstrumentedTest {
    private lateinit var context: Context
    private lateinit var sourceDb: SpaceDriveDatabase
    private lateinit var destinationDb: SpaceDriveDatabase
    private lateinit var sourceVault: KeystoreVault
    private lateinit var destinationVault: KeystoreVault
    private lateinit var sourceRepository: TaskRepository
    private lateinit var destinationRepository: TaskRepository
    private lateinit var sourceAlias: String
    private lateinit var destinationAlias: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        sourceAlias = "spacedrive.backup.source." + UUID.randomUUID()
        destinationAlias = "spacedrive.backup.destination." + UUID.randomUUID()
        sourceVault = KeystoreVault(sourceAlias)
        destinationVault = KeystoreVault(destinationAlias)
        sourceDb = Room.inMemoryDatabaseBuilder(context, SpaceDriveDatabase::class.java).build()
        destinationDb = Room.inMemoryDatabaseBuilder(context, SpaceDriveDatabase::class.java).build()
        sourceRepository = repository(sourceDb, sourceVault)
        destinationRepository = repository(destinationDb, destinationVault)
    }

    @After
    fun tearDown() {
        if (::sourceDb.isInitialized) sourceDb.close()
        if (::destinationDb.isInitialized) destinationDb.close()
        listOf(sourceAlias, destinationAlias).forEach { alias ->
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply {
                    load(null)
                    deleteEntry(alias)
                }
            }
        }
    }

    @Test
    fun encryptedBackupRestoresIntoFreshInstallationWithoutCopyingSessionsOrOverwritingData() = runBlocking {
        val sourceTask = sourceRepository.create("Prepare a private local action", localPlan())
        sourceRepository.approveStep(sourceTask.id, "local-note")
        sourceRepository.addLocalNote("source-install-private-note-91cfa0")
        sourceRepository.addMemory(
            title = "Source installation preference",
            category = MemoryCategory.PREFERENCE,
            content = "Keep important work local."
        )
        sourceRepository.saveSetting(
            "supabase_account_session_v1",
            "source-access-token-91cfa0|source-refresh-token-91cfa0|source-device-proof-91cfa0"
        )
        sourceRepository.saveSetting(
            "cloud_session_v1",
            "source-cloud-access-91cfa0|source-cloud-refresh-91cfa0"
        )
        sourceDb.openHelper.writableDatabase.execSQL(
            "INSERT INTO audit_events(id, taskId, eventType, encryptedDetails, createdAt) VALUES(?, ?, ?, ?, ?)",
            arrayOf<Any?>("source-audit-only", null, "SOURCE_INSTALL_ONLY", sourceVault.encrypt("source-audit-private"), System.currentTimeMillis())
        )

        // This database and alias represent another installation with its own local data/session.
        destinationRepository.addLocalNote("destination-install-existing-note")
        destinationRepository.saveSetting(
            "supabase_account_session_v1",
            "destination-access-token-must-remain-local"
        )
        val destinationTaskBefore = destinationRepository.create("Keep this existing task", localPlan())
        val destinationTaskCountBefore = destinationDb.taskDao().findAllForSync().size

        val snapshot = sourceRepository.createAppDataBackupSnapshot()
        val plaintext = AppDataBackupCodec.encode(snapshot)
        val plaintextText = String(plaintext, Charsets.UTF_8)
        assertFalse(plaintextText.contains("source-access-token-91cfa0"))
        assertFalse(plaintextText.contains("source-refresh-token-91cfa0"))
        assertFalse(plaintextText.contains("source-device-proof-91cfa0"))
        assertFalse(plaintextText.contains("source-audit-only"))
        assertFalse(plaintextText.contains("source-audit-private"))

        val passphrase = "Separate Installation Backup Passphrase"
        val encryptedArchive = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream(plaintext),
            encryptedArchive,
            passphrase,
            AppDataBackupCodec.MAX_PLAINTEXT_BYTES
        )
        plaintext.fill(0)
        val encryptedBytes = encryptedArchive.toByteArray()
        val encryptedText = String(encryptedBytes, Charsets.ISO_8859_1)
        assertFalse(encryptedText.contains("source-install-private-note-91cfa0"))
        assertFalse(encryptedText.contains("source-access-token-91cfa0"))

        val restoredPlaintext = ByteArrayOutputStream()
        PrivateBackupCrypto.decrypt(
            ByteArrayInputStream(encryptedBytes),
            restoredPlaintext,
            passphrase,
            AppDataBackupCodec.MAX_PLAINTEXT_BYTES
        )
        val decoded = AppDataBackupCodec.decode(restoredPlaintext.toByteArray())
        val counts = destinationRepository.restoreAppDataBackupSnapshot(decoded)

        assertEquals(1, counts.taskCount)
        assertEquals(1, counts.noteCount)
        assertEquals(1, counts.memoryCount)
        assertEquals(destinationTaskCountBefore + 1, destinationDb.taskDao().findAllForSync().size)
        assertTrue(destinationDb.noteDao().findAllForSync().any {
            destinationVault.decrypt(it.encryptedText) == "destination-install-existing-note"
        })
        assertTrue(destinationDb.noteDao().findAllForSync().any {
            destinationVault.decrypt(it.encryptedText) == "source-install-private-note-91cfa0"
        })
        assertTrue(destinationDb.agentMemoryDao().findAllForBackup().any {
            destinationVault.decrypt(it.encryptedTitle) == "Source installation preference" &&
                destinationVault.decrypt(it.encryptedContent) == "Keep important work local."
        })
        assertEquals("destination-access-token-must-remain-local", destinationRepository.loadSetting("supabase_account_session_v1"))
        assertNull(destinationRepository.loadSetting("cloud_session_v1"))
        assertEquals(destinationTaskBefore.id, destinationRepository.get(destinationTaskBefore.id)?.id)

        val importedTask = destinationDb.taskDao().findAllForSync().single {
            destinationVault.decrypt(it.encryptedRequest) == "Prepare a private local action"
        }
        assertNotEquals(sourceTask.id, importedTask.id)
        assertThrows(Exception::class.java) { sourceVault.decrypt(importedTask.encryptedRequest) }
        assertEquals("Prepare a private local action", destinationVault.decrypt(importedTask.encryptedRequest))
        val recoveredTask = destinationRepository.get(importedTask.id)!!
        assertEquals(TaskState.NEEDS_REVIEW, recoveredTask.state)
        assertNull(recoveredTask.approvedRevision)
        assertNull(recoveredTask.approvedPlanHash)
        assertEquals(StepStatus.AWAITING_APPROVAL, recoveredTask.plan.steps.single().status)

        val destinationAuditText = destinationDb.openHelper.writableDatabase.query(
            "SELECT eventType FROM audit_events"
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
        assertFalse(destinationAuditText.contains("SOURCE_INSTALL_ONLY"))
        assertTrue(destinationAuditText.contains("APP_DATA_BACKUP_RESTORED"))
    }

    @Test
    fun wrongPassphraseAndCorruptedArchiveAreRejectedBeforeDestinationChanges() = runBlocking {
        sourceRepository.addLocalNote("protected source record")
        val plaintext = AppDataBackupCodec.encode(sourceRepository.createAppDataBackupSnapshot())
        val encrypted = ByteArrayOutputStream()
        val passphrase = "Archive Integrity Test Passphrase"
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream(plaintext),
            encrypted,
            passphrase,
            AppDataBackupCodec.MAX_PLAINTEXT_BYTES
        )
        plaintext.fill(0)

        destinationRepository.addLocalNote("destination record must survive failed restore")
        val taskBefore = destinationDb.taskDao().findAllForSync().size
        val notesBefore = destinationDb.noteDao().findAllForSync().map { destinationVault.decrypt(it.encryptedText) }
        val validBytes = encrypted.toByteArray()

        assertThrows(IOException::class.java) {
            val output = ByteArrayOutputStream()
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(validBytes), output,
                "Incorrect Archive Passphrase", AppDataBackupCodec.MAX_PLAINTEXT_BYTES
            )
            AppDataBackupCodec.decode(output.toByteArray())
        }
        assertEquals(taskBefore, destinationDb.taskDao().findAllForSync().size)
        assertEquals(notesBefore, destinationDb.noteDao().findAllForSync().map { destinationVault.decrypt(it.encryptedText) })

        val corrupted = validBytes.copyOf().also { bytes ->
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x40).toByte()
        }
        assertThrows(IOException::class.java) {
            val output = ByteArrayOutputStream()
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(corrupted), output,
                passphrase, AppDataBackupCodec.MAX_PLAINTEXT_BYTES
            )
            AppDataBackupCodec.decode(output.toByteArray())
        }
        assertEquals(taskBefore, destinationDb.taskDao().findAllForSync().size)
        assertEquals(notesBefore, destinationDb.noteDao().findAllForSync().map { destinationVault.decrypt(it.encryptedText) })
    }

    private fun repository(database: SpaceDriveDatabase, vault: KeystoreVault) = TaskRepository(
        database.taskDao(),
        database.noteDao(),
        database.agentMemoryDao(),
        database.secureSettingDao(),
        database.auditDao(),
        database.syncMetadataDao(),
        database,
        vault
    )

    private fun localPlan() = TaskPlan(
        summary = "Save a private local note",
        steps = listOf(
            PlanStep(
                id = "local-note",
                capability = CapabilityId.SAVE_LOCAL_NOTE,
                target = "Private note",
                value = "A value requiring explicit approval",
                rationale = "Store the note only after the user reviews the plan.",
                risk = RiskLevel.LOW
            )
        ),
        limitations = emptyList()
    )
}
