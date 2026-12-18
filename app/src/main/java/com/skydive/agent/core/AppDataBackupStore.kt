package com.skydive.agent.core

import android.content.Context
import android.net.Uri
import com.skydive.agent.files.PrivateBackupCrypto
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * Full user-content backup for tasks, private notes and saved memories.
 * It intentionally excludes login sessions, device keys, audit records, models and media files.
 */
object AppDataBackupStore {
    suspend fun exportEncrypted(
        context: Context,
        destination: Uri,
        repository: TaskRepository,
        passphrase: String
    ): AppDataBackupResult {
        PrivateBackupCrypto.validatePassphrase(passphrase)
        val snapshot = repository.createAppDataBackupSnapshot()
        val bytes = AppDataBackupCodec.encode(snapshot)
        require(context.cacheDir.usableSpace >= bytes.size.toLong() + 2L * 1024L * 1024L) {
            "There is not enough free app storage to stage the application-data backup."
        }
        val temporary = temporaryFile(context, ".appdata")
        try {
            FileOutputStream(temporary).use { output ->
                PrivateBackupCrypto.encrypt(
                    ByteArrayInputStream(bytes),
                    output,
                    passphrase,
                    AppDataBackupCodec.MAX_PLAINTEXT_BYTES
                )
            }
            val target = context.contentResolver.openOutputStream(destination, "wt")
                ?: throw IOException("The selected backup destination could not be opened.")
            target.use { output ->
                FileInputStream(temporary).use { input -> input.copyTo(output) }
            }
            return AppDataBackupResult(
                taskCount = snapshot.tasks.size,
                noteCount = snapshot.notes.size,
                memoryCount = snapshot.memories.size,
                totalPlaintextBytes = bytes.size.toLong()
            )
        } finally {
            bytes.fill(0)
            temporary.delete()
        }
    }

    suspend fun restoreEncrypted(
        context: Context,
        source: Uri,
        repository: TaskRepository,
        passphrase: String
    ): AppDataBackupResult {
        PrivateBackupCrypto.validatePassphrase(passphrase)
        val plaintext = WipingByteArrayOutputStream()
        try {
            val input = context.contentResolver.openInputStream(source)
                ?: throw IOException("The selected data backup could not be opened.")
            input.use { encrypted ->
                PrivateBackupCrypto.decrypt(
                    encrypted,
                    plaintext,
                    passphrase,
                    AppDataBackupCodec.MAX_PLAINTEXT_BYTES
                )
            }
            val bytes = plaintext.toByteArray()
            try {
                val snapshot = AppDataBackupCodec.decode(bytes)
                val restored = repository.restoreAppDataBackupSnapshot(snapshot)
                return AppDataBackupResult(
                    taskCount = restored.taskCount,
                    noteCount = restored.noteCount,
                    memoryCount = restored.memoryCount,
                    totalPlaintextBytes = bytes.size.toLong()
                )
            } finally {
                bytes.fill(0)
                plaintext.wipe()
            }
        } finally {
            plaintext.wipe()
        }
    }

    private fun temporaryFile(context: Context, suffix: String): File =
        File(context.cacheDir, "spacedrive-appdata-" + UUID.randomUUID() + suffix)

    private class WipingByteArrayOutputStream : ByteArrayOutputStream() {
        fun wipe() {
            buf.fill(0)
            reset()
        }
    }
}
