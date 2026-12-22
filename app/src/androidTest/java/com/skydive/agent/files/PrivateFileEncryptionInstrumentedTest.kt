package com.skydive.agent.files

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.KeyStore
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PrivateFileEncryptionInstrumentedTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun keystoreEncryptionAuthenticatesMultiChunkFiles() {
        val plaintext = ByteArray(PrivateFileCrypto.CHUNK_BYTES * 2 + 37) { index ->
            (index % 251).toByte()
        }
        val encrypted = ByteArrayOutputStream()

        PrivateFileCrypto.encrypt(
            context,
            ByteArrayInputStream(plaintext),
            encrypted,
            plaintext.size.toLong()
        )

        val ciphertext = encrypted.toByteArray()
        assertFalse(ciphertext.contentEquals(plaintext))
        assertTrue(ciphertext.size > plaintext.size)
        assertEquals(
            PrivateFileCrypto.encryptedFileSize(plaintext.size.toLong()),
            ciphertext.size.toLong()
        )

        val restored = ByteArrayOutputStream()
        val restoredSize = PrivateFileCrypto.decrypt(
            context,
            ByteArrayInputStream(ciphertext),
            restored,
            plaintext.size.toLong()
        )
        assertEquals(plaintext.size.toLong(), restoredSize)
        assertArrayEquals(plaintext, restored.toByteArray())

        val tampered = ciphertext.copyOf()
        tampered[PrivateFileCrypto.CHUNK_BYTES / 2 + 32] =
            (tampered[PrivateFileCrypto.CHUNK_BYTES / 2 + 32].toInt() xor 0x01).toByte()
        assertThrowsIOException {
            PrivateFileCrypto.decrypt(
                context,
                ByteArrayInputStream(tampered),
                ByteArrayOutputStream(),
                plaintext.size.toLong()
            )
        }
    }

    @Test
    fun emptyFilesHaveAnAuthenticatedFooter() {
        val encrypted = ByteArrayOutputStream()
        assertEquals(
            0L,
            PrivateFileCrypto.encrypt(context, ByteArrayInputStream(byteArrayOf()), encrypted, 0L)
        )
        val restored = ByteArrayOutputStream()
        assertEquals(
            0L,
            PrivateFileCrypto.decrypt(
                context,
                ByteArrayInputStream(encrypted.toByteArray()),
                restored,
                0L
            )
        )
        assertTrue(restored.toByteArray().isEmpty())
    }

    @Test
    fun managedTextDocumentsAreEncryptedAndLegacyFilesMigrateWithoutDataLoss() {
        val fileName = "encrypted-" + UUID.randomUUID() + ".txt"
        val secretText = "Private document payload: " + UUID.randomUUID()
        val entry = PrivateFileStore.createTextDocument(
            context,
            "imported",
            fileName,
            secretText
        )
        val managedFile = File(File(context.filesDir, "imported"), entry.name)
        try {
            assertTrue(PrivateFileCrypto.isEncrypted(managedFile))
            assertFalse(
                String(managedFile.readBytes(), Charsets.ISO_8859_1).contains(secretText)
            )
            assertEquals(secretText.toByteArray().size.toLong(), entry.sizeBytes)
            assertEquals(secretText, PrivateFileStore.readTextDocument(context, "imported", entry.name))

            val legacyName = "legacy-" + UUID.randomUUID() + ".txt"
            val legacyText = "Existing private file that must survive migration."
            val legacyFile = File(File(context.filesDir, "operations").apply { mkdirs() }, legacyName)
            legacyFile.writeText(legacyText, Charsets.UTF_8)
            try {
                assertTrue(
                    PrivateFileStore.list(context).any {
                        it.bucket == "operations" && it.name == legacyName
                    }
                )
                assertTrue(PrivateFileCrypto.isEncrypted(legacyFile))
                assertEquals(
                    legacyText,
                    PrivateFileStore.readTextDocument(context, "operations", legacyName)
                )
            } finally {
                PrivateFileStore.delete(context, "operations", legacyName)
            }
        } finally {
            PrivateFileStore.delete(context, "imported", entry.name)
        }
    }

    @Test
    fun legacyPlaintextRemainsReadableWhenKeystoreKeyIsUnavailable() {
        val encryptedEntry = PrivateFileStore.createTextDocument(
            context,
            "imported",
            "key-loss-" + UUID.randomUUID() + ".txt",
            "Encrypted file requires its original Keystore key."
        )
        val legacyName = "legacy-readable-" + UUID.randomUUID() + ".txt"
        val legacyText = "Old plaintext data remains accessible while migration is blocked."
        val legacyFile = File(File(context.filesDir, "operations").apply { mkdirs() }, legacyName)
        legacyFile.writeText(legacyText, Charsets.UTF_8)

        try {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(PrivateFileCrypto.KEY_ALIAS)
            }

            val entries = PrivateFileStore.list(context)
            val unreadable = entries.single { it.bucket == "imported" && it.name == encryptedEntry.name }
            val legacy = entries.single { it.bucket == "operations" && it.name == legacyName }

            assertTrue(unreadable.integrityError != null)
            assertTrue(legacy.needsEncryption)
            assertEquals(
                legacyText,
                PrivateFileStore.readTextDocument(context, "operations", legacyName)
            )
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            assertFalse(keyStore.containsAlias(PrivateFileCrypto.KEY_ALIAS))
        } finally {
            // Delete works without the key so the test can safely re-establish
            // a fresh Keystore key for the remaining instrumentation suite.
            runCatching { PrivateFileStore.delete(context, "imported", encryptedEntry.name) }
            runCatching { PrivateFileStore.delete(context, "operations", legacyName) }
            runCatching {
                val fresh = PrivateFileStore.createTextDocument(
                    context,
                    "imported",
                    "fresh-key-" + UUID.randomUUID() + ".txt",
                    "A new key is created only after prior ciphertext is removed."
                )
                check(PrivateFileCrypto.isEncrypted(File(File(context.filesDir, "imported"), fresh.name)))
                PrivateFileStore.delete(context, "imported", fresh.name)
            }
        }
    }

    @Test
    fun completedCacheFilesAreEncryptedBeforeTheyEnterManagedBuckets() {
        val name = "captured-" + UUID.randomUUID() + ".txt"
        val content = "Camera and diagnostics use the same encrypted storage boundary."
        val staged = File(context.cacheDir, "spacedrive-capture-" + UUID.randomUUID() + ".txt")
        staged.writeText(content, Charsets.UTF_8)
        val entry = PrivateFileStore.importPlaintextFile(context, staged, "media", name)
        val stored = File(File(context.filesDir, "media"), entry.name)
        try {
            assertFalse(staged.exists())
            assertTrue(PrivateFileCrypto.isEncrypted(stored))
            assertFalse(String(stored.readBytes(), Charsets.ISO_8859_1).contains(content))
            assertEquals(content, PrivateFileStore.openReadStream(context, "media", entry.name)
                .bufferedReader(Charsets.UTF_8).use { it.readText() })
        } finally {
            staged.delete()
            PrivateFileStore.delete(context, "media", entry.name)
        }
    }

    @Test
    fun corruptManagedFileFooterIsRejectedBeforePlaintextIsOpened() {
        val entry = PrivateFileStore.createTextDocument(
            context,
            "imported",
            "tamper-" + UUID.randomUUID() + ".txt",
            "Tamper detection test."
        )
        val stored = File(File(context.filesDir, "imported"), entry.name)
        try {
            RandomAccessFile(stored, "rw").use { file ->
                file.seek(file.length() - 1)
                val last = file.read()
                file.seek(file.length() - 1)
                file.write(last xor 0x40)
            }
            val damagedEntry = PrivateFileStore.list(context).single {
                it.bucket == "imported" && it.name == entry.name
            }
            assertTrue(damagedEntry.integrityError != null)
            assertThrowsIOException {
                PrivateFileStore.openReadStream(context, "imported", entry.name)
            }
        } finally {
            PrivateFileStore.delete(context, "imported", entry.name)
        }
    }

    private fun assertThrowsIOException(block: () -> Unit) {
        val failure = runCatching(block).exceptionOrNull()
        assertTrue("Expected IOException, got $failure", failure is IOException)
    }
}
