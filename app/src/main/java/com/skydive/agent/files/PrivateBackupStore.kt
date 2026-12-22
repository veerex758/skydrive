package com.skydive.agent.files

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class PrivateBackupResult(
    val fileCount: Int,
    val totalBytes: Long
)

/**
 * Backs up only the three SpaceDrive-managed private-file buckets.
 * Room tasks, notes, saved memories, account credentials and model files are not included.
 */
object PrivateBackupStore {
    fun exportEncrypted(
        context: Context,
        destination: Uri,
        passphrase: String
    ): PrivateBackupResult {
        PrivateBackupCrypto.validatePassphrase(passphrase)
        val entries = PrivateFileStore.list(context)
        require(entries.none { it.integrityError != null }) {
            "One or more managed files could not be verified. Resolve or delete those files before creating a portable backup."
        }
        require(entries.size <= PrivateBackupPolicy.MAX_FILES) {
            "The backup contains more than " + PrivateBackupPolicy.MAX_FILES + " files."
        }
        val expectedBytes = entries.sumOf { it.sizeBytes }
        require(expectedBytes <= PrivateBackupPolicy.MAX_TOTAL_BYTES) {
            "The files exceed the 250 MB total backup limit."
        }
        require(context.cacheDir.usableSpace >= expectedBytes * 2L + 8L * 1024L * 1024L) {
            "There is not enough free app storage to stage decrypted files and the encrypted backup. Free up space and try again."
        }

        val zipFile = temporaryFile(context, ".zip")
        try {
            val totalBytes = writeArchive(context, entries, zipFile)
            val output = context.contentResolver.openOutputStream(destination, "wt")
                ?: throw IOException("The selected backup destination could not be opened.")
            output.use { target ->
                FileInputStream(zipFile).use { source ->
                    PrivateBackupCrypto.encrypt(
                        source,
                        target,
                        passphrase,
                        PrivateBackupPolicy.MAX_ARCHIVE_BYTES
                    )
                }
            }
            return PrivateBackupResult(entries.size, totalBytes)
        } finally {
            zipFile.delete()
        }
    }

    fun restoreEncrypted(
        context: Context,
        source: Uri,
        passphrase: String
    ): PrivateBackupResult {
        PrivateBackupCrypto.validatePassphrase(passphrase)
        require(context.cacheDir.usableSpace >=
            PrivateBackupPolicy.MAX_ARCHIVE_BYTES + 8L * 1024L * 1024L
        ) {
            "There is not enough free app storage to authenticate the backup. Free up space and try again."
        }
        val zipFile = temporaryFile(context, ".restore.zip")
        try {
            val input = context.contentResolver.openInputStream(source)
                ?: throw IOException("The selected backup could not be opened.")
            input.use { encrypted ->
                FileOutputStream(zipFile).use { plaintext ->
                    PrivateBackupCrypto.decrypt(
                        encrypted,
                        plaintext,
                        passphrase,
                        PrivateBackupPolicy.MAX_ARCHIVE_BYTES
                    )
                }
            }
            return restoreArchive(context, zipFile)
        } finally {
            zipFile.delete()
        }
    }

    private fun writeArchive(
        context: Context,
        entries: List<PrivateFileEntry>,
        destination: File
    ): Long {
        var totalBytes = 0L
        ZipOutputStream(BufferedOutputStream(FileOutputStream(destination))).use { zip ->
            entries.forEach { entry ->
                require(entry.sizeBytes in 0..PrivateBackupPolicy.MAX_FILE_BYTES) {
                    "File " + entry.name + " exceeds the 50 MB per-file backup limit."
                }
                require(totalBytes <= PrivateBackupPolicy.MAX_TOTAL_BYTES - entry.sizeBytes) {
                    "The files exceed the 250 MB total backup limit."
                }

                val path = entry.bucket + "/" + entry.name
                PrivateBackupPolicy.parseEntryPath(path)
                zip.putNextEntry(ZipEntry(path).apply { time = entry.lastModifiedMs })
                val remainingTotal = PrivateBackupPolicy.MAX_TOTAL_BYTES - totalBytes
                val copied = PrivateFileStore.openReadStream(context, entry.bucket, entry.name).use { source ->
                    BoundedFileCopy.copy(
                        source,
                        zip,
                        minOf(PrivateBackupPolicy.MAX_FILE_BYTES, remainingTotal)
                    )
                }
                require(copied == entry.sizeBytes) {
                    "A decrypted managed file did not match its authenticated size metadata."
                }
                totalBytes += copied
                zip.closeEntry()
            }
        }
        require(destination.length() <= PrivateBackupPolicy.MAX_ARCHIVE_BYTES) {
            "The compressed backup exceeds the 260 MB archive limit."
        }
        return totalBytes
    }

    private data class ArchiveEntry(
        val path: PrivateBackupPath,
        val archiveName: String,
        val sizeBytes: Long
    )

    private fun restoreArchive(context: Context, archive: File): PrivateBackupResult {
        require(archive.length() <= PrivateBackupPolicy.MAX_ARCHIVE_BYTES) {
            "The backup archive exceeds the 260 MB compressed limit."
        }

        // Validate all paths, duplicate names and declared sizes before writing restored files.
        val archiveEntries = ZipFile(archive).use { zip ->
            val seen = mutableSetOf<String>()
            val result = mutableListOf<ArchiveEntry>()
            val entries = zip.entries()
            var declaredTotal = 0L
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                require(!entry.isDirectory) { "The backup contains an unsupported directory entry." }
                require(result.size < PrivateBackupPolicy.MAX_FILES) {
                    "The backup contains more than " + PrivateBackupPolicy.MAX_FILES + " files."
                }
                val path = PrivateBackupPolicy.parseEntryPath(entry.name)
                require(seen.add(entry.name)) { "The backup contains duplicate file paths." }
                require(entry.size in 0..PrivateBackupPolicy.MAX_FILE_BYTES) {
                    "A backup file exceeds the 50 MB per-file restore limit."
                }
                require(declaredTotal <= PrivateBackupPolicy.MAX_TOTAL_BYTES - entry.size) {
                    "The backup exceeds the 250 MB total restore limit."
                }
                declaredTotal += entry.size
                result += ArchiveEntry(path, entry.name, entry.size)
            }
            result
        }

        val declaredTotalBytes = archiveEntries.sumOf { it.sizeBytes }
        require(context.cacheDir.usableSpace >= declaredTotalBytes + 8L * 1024L * 1024L) {
            "There is not enough free app storage to stage this restore. Free up space and try again."
        }
        val stagingDirectory = File(
            context.cacheDir,
            "spacedrive-restore-" + UUID.randomUUID()
        )
        require(stagingDirectory.mkdir()) {
            "SpaceDrive could not create temporary restore storage."
        }
        try {
            val stagedFiles = mutableListOf<Pair<ArchiveEntry, File>>()
            ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
                archiveEntries.forEachIndexed { index, archiveEntry ->
                    val entry = zip.nextEntry
                        ?: throw IOException("The backup ended before all files were restored.")
                    require(entry.name == archiveEntry.archiveName && !entry.isDirectory) {
                        "The backup archive changed while it was being restored."
                    }
                    val stagedFile = File(stagingDirectory, "entry-" + index + ".tmp")
                    val copied = FileOutputStream(stagedFile).use { output ->
                        BoundedFileCopy.copy(
                            zip,
                            output,
                            minOf(
                                PrivateBackupPolicy.MAX_FILE_BYTES,
                                PrivateBackupPolicy.MAX_TOTAL_BYTES -
                                    stagedFiles.sumOf { it.first.sizeBytes }
                            )
                        )
                    }
                    zip.closeEntry()
                    require(copied == archiveEntry.sizeBytes) {
                        "A backup file did not match its authenticated size."
                    }
                    stagedFiles += archiveEntry to stagedFile
                }
                require(zip.nextEntry == null) { "The backup contains unlisted files." }
            }

            // Commit only after authentication, path checks and bounded extraction all succeed.
            // Restore names are collision-safe; roll back this batch if the commit hits a disk error.
            val committed = mutableListOf<PrivateFileEntry>()
            try {
                stagedFiles.forEach { (entry, stagedFile) ->
                    committed += PrivateFileStore.restoreStagedFile(
                        context,
                        entry.path.bucket,
                        entry.path.name,
                        stagedFile
                    )
                }
            } catch (failure: Exception) {
                committed.asReversed().forEach { restored ->
                    runCatching {
                        PrivateFileStore.delete(context, restored.bucket, restored.name)
                    }
                }
                throw failure
            }
            val restoredBytes = stagedFiles.sumOf { it.first.sizeBytes }
            return PrivateBackupResult(committed.size, restoredBytes)
        } finally {
            stagingDirectory.deleteRecursively()
        }
    }

    private fun temporaryFile(context: Context, suffix: String): File =
        File(context.cacheDir, "spacedrive-backup-" + UUID.randomUUID() + suffix)
}
