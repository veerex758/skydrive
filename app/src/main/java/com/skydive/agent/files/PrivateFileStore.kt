package com.skydive.agent.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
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
    private val allowedBuckets = setOf("media", "operations", "imported")

    fun list(context: Context): List<PrivateFileEntry> {
        val root = context.filesDir.canonicalFile
        return allowedBuckets.flatMap { bucket ->
            val directory = File(root, bucket)
            if (!directory.exists()) emptyList()
            else directory.listFiles().orEmpty()
                .filter { file ->
                    file.isFile &&
                        !file.name.startsWith(".") &&
                        runCatching { file.canonicalFile.parentFile == directory.canonicalFile }.getOrDefault(false)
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
            if (!temporary.renameTo(target)) {
                throw IOException("The imported document could not be moved into private storage.")
            }
            return target.toEntry("imported")
        } catch (failure: Exception) {
            temporary.delete()
            throw failure
        }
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
        if (!source.renameTo(target)) throw IOException("The file could not be renamed.")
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
        val file = File(directory, safeName).canonicalFile
        require(file.parentFile == directory && file.isFile && !file.name.startsWith(".")) {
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
        require(directory.canonicalFile.parentFile == root) { "The private file directory is invalid." }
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
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = source.read(buffer)
            if (count < 0) break
            total += count
            if (total > maximumBytes) {
                throw IOException("The selected file is larger than the 50 MB import limit.")
            }
            destination.write(buffer, 0, count)
        }
        destination.flush()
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
