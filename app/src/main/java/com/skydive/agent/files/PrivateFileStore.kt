package com.skydive.agent.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

data class PrivateFileEntry(
    val bucket: String,
    val name: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val mimeType: String,
    val integrityError: String? = null,
    val needsEncryption: Boolean = false
)

object PrivateFileStore {
    const val MAX_IMPORT_BYTES = 50L * 1024L * 1024L
    const val MAX_TEXT_DOCUMENT_BYTES = 1L * 1024L * 1024L
    const val MAX_MANAGED_FILE_BYTES = 1024L * 1024L * 1024L

    private val allowedBuckets = setOf("media", "operations", "imported")
    private val migrationLock = Any()
    private val encryptedMarkerPrefix = "SPACEDRIVE-FILE-V1".toByteArray(Charsets.US_ASCII)

    /**
     * Scans managed buckets and upgrades legacy plaintext files in place.
     * An upgrade is atomic: the original stays in place unless its encrypted
     * replacement has been completely written and authenticated.
     */
    fun list(context: Context): List<PrivateFileEntry> {
        cleanupAbandonedTemporaryFiles(context)
        val root = context.filesDir.canonicalFile
        return allowedBuckets.flatMap { bucket ->
            val directory = File(root, bucket)
            val canonicalDirectory = runCatching { directory.canonicalFile }.getOrNull()
            if (!directory.exists() || canonicalDirectory != directory.absoluteFile) {
                emptyList()
            } else {
                directory.listFiles().orEmpty()
                    .filter { file ->
                        file.isFile &&
                            !file.name.startsWith(".") &&
                            runCatching {
                                file.canonicalFile == file.absoluteFile &&
                                    file.canonicalFile.parentFile == canonicalDirectory
                            }.getOrDefault(false)
                    }
                    .map { file ->
                        runCatching {
                            ensureEncrypted(context, file)
                            file.toEntry(context, bucket)
                        }.getOrElse {
                            if (hasEncryptedMarkerPrefix(file)) {
                                file.toUnreadableEntry(bucket)
                            } else {
                                file.toLegacyEntry(bucket)
                            }
                        }
                    }
            }
        }.sortedByDescending { it.lastModifiedMs }
    }

    fun importDocument(context: Context, uri: Uri): PrivateFileEntry {
        val resolver = context.contentResolver
        val displayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "imported-file"

        val safeName = sanitizeFileName(displayName)
        val stagedPlaintext = cacheTemporaryFile(context, "spacedrive-import-")
        try {
            val input = resolver.openInputStream(uri)
                ?: throw IOException("The selected document could not be opened.")
            input.use { source ->
                FileOutputStream(stagedPlaintext).use { destination ->
                    copyBounded(source, destination, MAX_IMPORT_BYTES)
                    destination.fd.sync()
                }
            }
            return storePlaintextFile(context, stagedPlaintext, "imported", safeName)
        } finally {
            stagedPlaintext.delete()
        }
    }

    /**
     * Imports a completed temporary file from SpaceDrive's own cache directory.
     * Used by camera capture and diagnostics so the persistent managed copy is
     * encrypted before it becomes visible in a bucket.
     */
    fun importPlaintextFile(
        context: Context,
        source: File,
        bucket: String,
        rawName: String
    ): PrivateFileEntry {
        val cacheRoot = context.cacheDir.canonicalFile
        val canonicalSource = source.canonicalFile
        require(
            canonicalSource.isFile &&
                canonicalSource.path.startsWith(cacheRoot.path + File.separator)
        ) { "Only a completed temporary file inside SpaceDrive's cache can be imported this way." }
        val entry = storePlaintextFile(context, canonicalSource, bucket, sanitizeFileName(rawName))
        // The caller transfers ownership of this completed cache staging file.
        // Remove the plaintext source as soon as the authenticated encrypted copy
        // has been committed to the managed bucket.
        if (canonicalSource.exists() && !canonicalSource.delete()) {
            runCatching { delete(context, bucket, entry.name) }
            throw IOException("The temporary plaintext file could not be removed after encryption.")
        }
        return entry
    }

    fun search(context: Context, query: String): List<PrivateFileEntry> {
        val cleanQuery = query.trim()
        require(cleanQuery.length <= 120) { "File search is limited to 120 characters." }
        val entries = list(context).take(200)
        if (cleanQuery.isBlank()) return entries
        return entries.filter { entry ->
            entry.name.contains(cleanQuery, ignoreCase = true) ||
                entry.bucket.contains(cleanQuery, ignoreCase = true) ||
                (PrivateTextDocumentPolicy.isEditableName(entry.name) &&
                    runCatching {
                        readTextDocument(context, entry.bucket, entry.name)
                            .contains(cleanQuery, ignoreCase = true)
                    }.getOrDefault(false))
        }
    }

    fun createTextDocument(
        context: Context,
        bucket: String,
        rawName: String,
        content: String
    ): PrivateFileEntry {
        val safeName = PrivateTextDocumentPolicy.normalizeName(sanitizeFileName(rawName))
        val plaintext = PrivateTextDocumentPolicy.encode(content)
        val staged = cacheTemporaryFile(context, "spacedrive-text-")
        try {
            FileOutputStream(staged).use { output ->
                output.write(plaintext)
                output.fd.sync()
            }
            return storePlaintextFile(context, staged, bucket, safeName)
        } finally {
            plaintext.fill(0)
            staged.delete()
        }
    }

    fun readTextDocument(context: Context, bucket: String, name: String): String {
        val file = resolve(context, bucket, name)
        require(PrivateTextDocumentPolicy.isEditableName(file.name)) {
            "Only TXT, Markdown and CSV documents can be edited in SpaceDrive."
        }
        val bytes = if (PrivateFileCrypto.isEncrypted(file)) {
            val output = ByteArrayOutputStream()
            FileInputStream(file).use { source ->
                PrivateFileCrypto.decrypt(context, source, output, MAX_TEXT_DOCUMENT_BYTES)
            }
            output.toByteArray()
        } else {
            require(file.length() <= MAX_TEXT_DOCUMENT_BYTES) {
                "This text document exceeds the 1 MB editing limit."
            }
            file.readBytes()
        }
        return String(bytes, StandardCharsets.UTF_8)
    }

    fun updateTextDocument(
        context: Context,
        bucket: String,
        name: String,
        content: String
    ): PrivateFileEntry {
        val source = resolve(context, bucket, name)
        require(PrivateTextDocumentPolicy.isEditableName(source.name)) {
            "Only TXT, Markdown and CSV documents can be edited in SpaceDrive."
        }
        val plaintext = PrivateTextDocumentPolicy.encode(content)
        val staged = cacheTemporaryFile(context, "spacedrive-edit-")
        val encrypted = File(source.parentFile, ".encrypt-" + UUID.randomUUID() + ".partial")
        try {
            FileOutputStream(staged).use { output ->
                output.write(plaintext)
                output.fd.sync()
            }
            encryptToFile(context, staged, encrypted)
            moveAtomically(encrypted, source, replace = true)
            return source.toEntry(context, bucket)
        } finally {
            plaintext.fill(0)
            staged.delete()
            encrypted.delete()
        }
    }

    fun move(
        context: Context,
        sourceBucket: String,
        name: String,
        destinationBucket: String
    ): PrivateFileEntry {
        val source = resolve(context, sourceBucket, name)
        val destination = bucketDirectory(context, destinationBucket).canonicalFile
        if (source.parentFile == destination) return source.toEntry(context, sourceBucket)
        val target = File(destination, source.name).canonicalFile
        require(target.parentFile == destination) { "The destination path is invalid." }
        require(!target.exists()) { "A file with that name already exists in the destination." }
        moveAtomically(source, target, replace = false)
        return target.toEntry(context, destinationBucket)
    }

    private fun moveAtomically(source: File, target: File, replace: Boolean) {
        if (!replace) {
            Files.move(source.toPath(), target.toPath())
            return
        }
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /**
     * Returns a stream over an authenticated plaintext staging copy. The full
     * ciphertext (including its footer) is validated before the stream is
     * returned; closing it removes the temporary plaintext file.
     */
    internal fun openReadStream(context: Context, bucket: String, name: String) =
        openVerifiedPlaintextStream(context, resolve(context, bucket, name))

    private fun openVerifiedPlaintextStream(context: Context, encryptedFile: File) =
        run {
            if (!PrivateFileCrypto.isEncrypted(encryptedFile)) {
                return@run FileInputStream(encryptedFile)
            }
            val expectedBytes = PrivateFileCrypto.plaintextSize(
                context,
                encryptedFile,
                MAX_MANAGED_FILE_BYTES
            )
            require(context.cacheDir.usableSpace >= expectedBytes + 4L * 1024L * 1024L) {
                "There is not enough free app storage to safely stage this decrypted file."
            }
            val temporary = cacheTemporaryFile(context, "spacedrive-decrypted-")
            try {
                val decryptedBytes = FileInputStream(encryptedFile).use { source ->
                    FileOutputStream(temporary).use { destination ->
                        val count = PrivateFileCrypto.decrypt(
                            context,
                            source,
                            destination,
                            MAX_MANAGED_FILE_BYTES
                        )
                        destination.fd.sync()
                        count
                    }
                }
                require(decryptedBytes == expectedBytes) {
                    "The decrypted file length does not match its authenticated metadata."
                }
                val stream = temporary.inputStream()
                object : FilterInputStream(stream) {
                    override fun close() {
                        try {
                            super.close()
                        } finally {
                            temporary.delete()
                        }
                    }
                }
            } catch (failure: Exception) {
                temporary.delete()
                throw failure
            }
        }

    internal fun restoreStagedFile(
        context: Context,
        bucket: String,
        name: String,
        stagedFile: File
    ): PrivateFileEntry {
        val directory = bucketDirectory(context, bucket)
        val safeName = sanitizeFileName(name)
        require(safeName == name && !name.startsWith('.')) { "The backup contains an unsafe file name." }
        val stagedParent = stagedFile.canonicalFile.parentFile
        require(
            stagedFile.isFile &&
                stagedParent != null &&
                stagedParent.parentFile == context.cacheDir.canonicalFile &&
                stagedParent.name.startsWith("spacedrive-restore-")
        ) {
            "The staged backup file is not inside SpaceDrive temporary storage."
        }
        require(stagedFile.length() <= PrivateBackupPolicy.MAX_FILE_BYTES) {
            "A restored file exceeds the 50 MB per-file limit."
        }
        return try {
            storePlaintextFile(context, stagedFile, bucket, safeName)
        } finally {
            stagedFile.delete()
        }
    }

    fun exportDocument(context: Context, bucket: String, name: String, destination: Uri) {
        val input = openReadStream(context, bucket, name)
        try {
            val output = context.contentResolver.openOutputStream(destination, "wt")
                ?: throw IOException("The selected export destination could not be opened.")
            input.use { source ->
                output.use { target ->
                    source.copyTo(target)
                }
            }
        } catch (failure: Exception) {
            input.close()
            throw failure
        }
    }

    fun rename(context: Context, bucket: String, oldName: String, newName: String): PrivateFileEntry {
        val source = resolve(context, bucket, oldName)
        val safeName = sanitizeFileName(newName)
        if (safeName == source.name) return source.toEntry(context, bucket)
        val directory = bucketDirectory(context, bucket)
        val target = File(directory, safeName).canonicalFile
        require(target.parentFile == directory.canonicalFile) { "The new name is not valid." }
        require(!target.exists()) { "A file with that name already exists." }
        moveAtomically(source, target, replace = false)
        return target.toEntry(context, bucket)
    }

    fun delete(context: Context, bucket: String, name: String) {
        // Deletion must remain available even when the Keystore key is invalidated
        // or a file fails authentication; no decryption is needed to remove it.
        val directory = bucketDirectory(context, bucket).canonicalFile
        val safeName = sanitizeFileName(name)
        require(safeName == name) { "The file name is not valid." }
        val requestedFile = File(directory, safeName)
        val file = requestedFile.canonicalFile
        require(
            file == requestedFile.absoluteFile &&
                file.parentFile == directory &&
                file.isFile &&
                !file.name.startsWith(".")
        ) {
            "The requested private file could not be found."
        }
        if (!file.delete()) throw IOException("The file could not be deleted.")
    }

    private fun storePlaintextFile(
        context: Context,
        source: File,
        bucket: String,
        rawName: String
    ): PrivateFileEntry {
        val directory = bucketDirectory(context, bucket)
        val safeName = sanitizeFileName(rawName)
        val target = uniqueFile(directory, safeName)
        val encrypted = File(directory, ".encrypt-" + UUID.randomUUID() + ".partial")
        try {
            encryptToFile(context, source, encrypted)
            moveAtomically(encrypted, target, replace = false)
            return target.toEntry(context, bucket)
        } finally {
            encrypted.delete()
        }
    }

    private fun encryptToFile(context: Context, source: File, destination: File): Long {
        require(source.length() <= MAX_MANAGED_FILE_BYTES) {
            "The file exceeds SpaceDrive's 1 GB managed-file limit."
        }
        val bytes = FileInputStream(source).use { input ->
            FileOutputStream(destination).use { output ->
                val encryptedBytes = PrivateFileCrypto.encrypt(
                    context,
                    input,
                    output,
                    MAX_MANAGED_FILE_BYTES
                )
                output.fd.sync()
                encryptedBytes
            }
        }

        // Authenticate the footer and check the exact encoded length before publish.
        // Full chunk authentication still occurs before any read/export exposes plaintext.
        val verifiedBytes = PrivateFileCrypto.plaintextSize(
            context,
            destination,
            MAX_MANAGED_FILE_BYTES
        )
        require(
            bytes == source.length() &&
                verifiedBytes == bytes &&
                destination.length() == PrivateFileCrypto.encryptedFileSize(bytes)
        ) { "The encrypted file did not pass its length and footer verification." }
        return bytes
    }

    private fun ensureEncrypted(context: Context, file: File): Long = synchronized(migrationLock) {
        if (PrivateFileCrypto.isEncrypted(file)) {
            return@synchronized PrivateFileCrypto.plaintextSize(context, file, MAX_MANAGED_FILE_BYTES)
        }

        if (hasEncryptedMarkerPrefix(file)) {
            throw IOException("A managed file appears encrypted but its header is damaged. It was left unchanged.")
        }

        val modified = file.lastModified()
        val encrypted = File(file.parentFile, ".migrate-" + UUID.randomUUID() + ".partial")
        try {
            val plaintextBytes = encryptToFile(context, file, encrypted)
            moveAtomically(encrypted, file, replace = true)
            file.setLastModified(modified)
            plaintextBytes
        } finally {
            encrypted.delete()
        }
    }

    private fun hasEncryptedMarkerPrefix(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < encryptedMarkerPrefix.size.toLong()) return@runCatching false
        val prefixLength = minOf(file.length(), encryptedMarkerPrefix.size.toLong()).toInt()
        FileInputStream(file).use { input ->
            val prefix = ByteArray(prefixLength)
            var offset = 0
            while (offset < prefix.size) {
                val read = input.read(prefix, offset, prefix.size - offset)
                if (read < 0) return@use false
                offset += read
            }
            prefix.contentEquals(encryptedMarkerPrefix.copyOf(prefixLength))
        }
    }.getOrDefault(false)

    private fun resolve(context: Context, bucket: String, name: String): File {
        val directory = bucketDirectory(context, bucket).canonicalFile
        val safeName = sanitizeFileName(name)
        require(safeName == name) { "The file name is not valid." }
        val requestedFile = File(directory, safeName)
        val file = requestedFile.canonicalFile
        require(
            file == requestedFile.absoluteFile &&
                file.parentFile == directory &&
                file.isFile &&
                !file.name.startsWith(".")
        ) {
            "The requested private file could not be found."
        }
        try {
            ensureEncrypted(context, file)
        } catch (failure: Exception) {
            // A legacy plaintext file remains usable if migration cannot proceed
            // (for example, low storage or a temporarily unavailable Keystore).
            // Files with the current format marker are never treated as plaintext.
            if (hasEncryptedMarkerPrefix(file)) throw failure
        }
        return file
    }

    private fun bucketDirectory(context: Context, bucket: String): File {
        require(bucket in allowedBuckets) { "That file category is not managed by SpaceDrive." }
        val root = context.filesDir.canonicalFile
        val directory = File(root, bucket)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("The private file directory could not be created.")
        }
        require(directory.canonicalFile == directory.absoluteFile && directory.canonicalFile.parentFile == root) {
            "The private file directory is invalid."
        }
        return directory
    }

    private fun cacheTemporaryFile(context: Context, prefix: String): File =
        File(context.cacheDir, prefix + UUID.randomUUID() + ".tmp")

    /**
     * Remove abandoned plaintext staging files after an interrupted import,
     * capture, backup or export. Recent files are left alone so an active
     * capture or export is never removed by a concurrent file-list refresh.
     */
    private fun cleanupAbandonedTemporaryFiles(context: Context) {
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        val cachePrefixes = listOf(
            "spacedrive-capture-",
            "spacedrive-diagnostics-",
            "spacedrive-import-",
            "spacedrive-text-",
            "spacedrive-edit-",
            "spacedrive-decrypted-",
            "spacedrive-backup-"
        )
        context.cacheDir.listFiles().orEmpty()
            .filter { file ->
                file.lastModified() in 1..cutoff &&
                    (cachePrefixes.any { prefix -> file.name.startsWith(prefix) } ||
                        file.name.startsWith("spacedrive-restore-"))
            }
            .forEach { file -> runCatching { file.deleteRecursively() } }

        allowedBuckets.forEach { bucket ->
            File(context.filesDir, bucket).listFiles().orEmpty()
                .filter { file ->
                    file.name.startsWith(".encrypt-") || file.name.startsWith(".migrate-")
                }
                .filter { it.lastModified() in 1..cutoff }
                .forEach { file -> runCatching { file.delete() } }
        }
    }

    private fun uniqueFile(directory: File, requestedName: String): File {
        var candidate = File(directory, requestedName)
        if (!candidate.exists()) return candidate
        val extension = candidate.extension.takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        val stem = if (extension.isEmpty()) candidate.name else candidate.name.removeSuffix(extension)
        var suffix = 2
        while (candidate.exists()) {
            candidate = File(directory, "$stem ($suffix)$extension")
            suffix++
        }
        return candidate
    }

    internal fun sanitizeFileName(raw: String): String {
        val leaf = raw.trim().substringAfterLast('/').substringAfterLast('\\')
        val cleaned = leaf
            .replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .replace(Regex("\\.{2,}"), ".")
            .trim('.', ' ', '_')
            .take(100)
        require(cleaned.isNotBlank() && cleaned != "." && cleaned != "..") {
            "Choose a file name containing letters or numbers."
        }
        return cleaned
    }

    private fun File.toEntry(context: Context, bucket: String) = PrivateFileEntry(
        bucket = bucket,
        name = name,
        sizeBytes = if (PrivateFileCrypto.isEncrypted(this)) {
            PrivateFileCrypto.plaintextSize(context, this, MAX_MANAGED_FILE_BYTES)
        } else {
            length()
        },
        lastModifiedMs = lastModified(),
        mimeType = mimeTypeFor(name),
        needsEncryption = !PrivateFileCrypto.isEncrypted(this)
    )

    private fun File.toLegacyEntry(bucket: String) = PrivateFileEntry(
        bucket = bucket,
        name = name,
        sizeBytes = length(),
        lastModifiedMs = lastModified(),
        mimeType = mimeTypeFor(name),
        needsEncryption = true
    )

    private fun File.toUnreadableEntry(bucket: String) = PrivateFileEntry(
        bucket = bucket,
        name = name,
        sizeBytes = length(),
        lastModifiedMs = lastModified(),
        mimeType = mimeTypeFor(name),
        integrityError = "The file integrity or encryption state could not be verified on this installation."
    )

    private fun copyBounded(
        source: java.io.InputStream,
        destination: java.io.OutputStream,
        maximumBytes: Long
    ) {
        BoundedFileCopy.copy(source, destination, maximumBytes)
    }

    private fun mimeTypeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "txt" -> "text/plain"
        "md" -> "text/markdown"
        "pdf" -> "application/pdf"
        "csv" -> "text/csv"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "mp4" -> "video/mp4"
        else -> "application/octet-stream"
    }

}
