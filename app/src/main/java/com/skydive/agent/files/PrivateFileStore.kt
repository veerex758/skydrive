package com.skydive.agent.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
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
    val mimeType: String
)

object PrivateFileStore {
    const val MAX_IMPORT_BYTES = 50L * 1024L * 1024L
    const val MAX_TEXT_DOCUMENT_BYTES = 1L * 1024L * 1024L
    private val allowedBuckets = setOf("media", "operations", "imported")

    fun list(context: Context): List<PrivateFileEntry> {
        val root = context.filesDir.canonicalFile
        return allowedBuckets.flatMap { bucket ->
            val directory = File(root, bucket)
            val canonicalDirectory = runCatching { directory.canonicalFile }.getOrNull()
            if (!directory.exists() || canonicalDirectory != directory.absoluteFile) emptyList()
            else directory.listFiles().orEmpty()
                .filter { file ->
                    file.isFile &&
                        !file.name.startsWith(".") &&
                        runCatching {
                            file.canonicalFile == file.absoluteFile &&
                                file.canonicalFile.parentFile == canonicalDirectory
                        }.getOrDefault(false)
                }
                .map { file -> file.toEntry(bucket) }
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
        val directory = bucketDirectory(context, "imported")
        val target = uniqueFile(directory, safeName)
        val temporary = File(directory, ".import-" + UUID.randomUUID() + ".partial")

        try {
            val input = resolver.openInputStream(uri)
                ?: throw IOException("The selected document could not be opened.")
            input.use { source ->
                temporary.outputStream().use { destination ->
                    copyBounded(source, destination, MAX_IMPORT_BYTES)
                }
            }
            moveAtomically(temporary, target, replace = false)
            return target.toEntry("imported")
        } catch (failure: Exception) {
            temporary.delete()
            throw failure
        }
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
        val bytes = PrivateTextDocumentPolicy.encode(content)
        val directory = bucketDirectory(context, bucket)
        val target = uniqueFile(directory, safeName)
        val temporary = File(directory, ".create-" + UUID.randomUUID() + ".partial")
        try {
            temporary.writeBytes(bytes)
            moveAtomically(temporary, target, replace = false)
            return target.toEntry(bucket)
        } catch (failure: Exception) {
            temporary.delete()
            throw failure
        }
    }

    fun readTextDocument(context: Context, bucket: String, name: String): String {
        val file = resolve(context, bucket, name)
        require(PrivateTextDocumentPolicy.isEditableName(file.name)) {
            "Only TXT, Markdown and CSV documents can be edited in SpaceDrive."
        }
        require(file.length() <= MAX_TEXT_DOCUMENT_BYTES) {
            "This text document exceeds the 1 MB editing limit."
        }
        return String(file.readBytes(), StandardCharsets.UTF_8)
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
        val bytes = PrivateTextDocumentPolicy.encode(content)
        val temporary = File(source.parentFile, ".edit-" + UUID.randomUUID() + ".partial")
        try {
            temporary.writeBytes(bytes)
            moveAtomically(temporary, source, replace = true)
            return source.toEntry(bucket)
        } catch (failure: Exception) {
            temporary.delete()
            throw failure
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
        if (source.parentFile == destination) return source.toEntry(sourceBucket)
        val target = File(destination, source.name).canonicalFile
        require(target.parentFile == destination) { "The destination path is invalid." }
        require(!target.exists()) { "A file with that name already exists in the destination." }
        moveAtomically(source, target, replace = false)
        return target.toEntry(destinationBucket)
    }

    private fun moveAtomically(source: File, target: File, replace: Boolean) {
        if (!replace) {
            // Keep CREATE semantics: a concurrent file must never be overwritten.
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

    internal fun openReadStream(context: Context, bucket: String, name: String) =
        resolve(context, bucket, name).inputStream()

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
        require(stagedFile.length() <= MAX_IMPORT_BYTES) {
            "A restored file exceeds the 50 MB per-file limit."
        }
        val target = uniqueFile(directory, safeName)
        moveAtomically(stagedFile, target, replace = false)
        return target.toEntry(bucket)
    }

    fun exportDocument(context: Context, bucket: String, name: String, destination: Uri) {
        val source = resolve(context, bucket, name)
        val output = context.contentResolver.openOutputStream(destination, "wt")
            ?: throw IOException("The selected export destination could not be opened.")
        source.inputStream().use { input ->
            output.use { target ->
                input.copyTo(target)
            }
        }
    }

    fun rename(context: Context, bucket: String, oldName: String, newName: String): PrivateFileEntry {
        val source = resolve(context, bucket, oldName)
        val safeName = sanitizeFileName(newName)
        if (safeName == source.name) return source.toEntry(bucket)
        val directory = bucketDirectory(context, bucket)
        val target = File(directory, safeName).canonicalFile
        require(target.parentFile == directory.canonicalFile) { "The new name is not valid." }
        require(!target.exists()) { "A file with that name already exists." }
        moveAtomically(source, target, replace = false)
        return target.toEntry(bucket)
    }

    fun delete(context: Context, bucket: String, name: String) {
        val file = resolve(context, bucket, name)
        if (!file.delete()) throw IOException("The file could not be deleted.")
    }

    fun sanitizeFileName(raw: String): String {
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

    private fun copyBounded(
        source: java.io.InputStream,
        destination: java.io.OutputStream,
        maximumBytes: Long
    ) {
        BoundedFileCopy.copy(source, destination, maximumBytes)
    }

    private fun File.toEntry(bucket: String) = PrivateFileEntry(
        bucket = bucket,
        name = name,
        sizeBytes = length(),
        lastModifiedMs = lastModified(),
        mimeType = mimeTypeFor(name)
    )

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
