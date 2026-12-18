package com.skydive.agent.files

data class PrivateBackupPath(
    val bucket: String,
    val name: String
)

/** Strict archive-path and expansion limits for imported backup files. */
object PrivateBackupPolicy {
    const val MAX_FILES = 200
    const val MAX_FILE_BYTES = 50L * 1024L * 1024L
    const val MAX_TOTAL_BYTES = 250L * 1024L * 1024L
    const val MAX_ARCHIVE_BYTES = 260L * 1024L * 1024L

    private val allowedBuckets = setOf("media", "operations", "imported")

    fun parseEntryPath(path: String): PrivateBackupPath {
        require(path.isNotBlank() && path.length <= 256) { "A backup file path is invalid." }
        require(!path.startsWith('/') && !path.contains('\\') && !path.contains('\u0000')) {
            "The backup contains an unsafe file path."
        }
        val parts = path.split('/')
        require(parts.size == 2) { "Backup entries must be inside one SpaceDrive private folder." }
        val bucket = parts[0]
        val name = parts[1]
        require(bucket in allowedBuckets) { "The backup contains an unsupported private folder." }
        require(name.isNotBlank() && !name.startsWith('.')) { "The backup contains a hidden or empty file name." }
        require(PrivateFileStore.sanitizeFileName(name) == name) {
            "The backup contains an unsafe file name."
        }
        return PrivateBackupPath(bucket, name)
    }
}
