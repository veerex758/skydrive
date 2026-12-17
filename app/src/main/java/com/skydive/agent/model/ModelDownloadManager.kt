package com.skydive.agent.model

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.skydive.agent.core.ModelGeneration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

data class DownloadSnapshot(
    val id: Long,
    val state: State,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val message: String? = null
) {
    enum class State { QUEUED, RUNNING, PAUSED, SUCCESSFUL, FAILED, MISSING }
    val percent: Int
        get() = if (totalBytes <= 0L) 0 else ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
}

class ModelDownloadManager(context: Context) {
    private val appContext = context.applicationContext
    private val downloadManager = appContext.getSystemService(DownloadManager::class.java)
    private val preferences = appContext.getSharedPreferences("spacedrive-model-manager", Context.MODE_PRIVATE)

    fun installedModelFile(): File =
        File(File(appContext.filesDir, "models"), MODEL_FILE_NAME)

    fun currentDownloadId(): Long? {
        val stored = preferences.getLong(KEY_DOWNLOAD_ID, INVALID_ID)
        return stored.takeIf { it != INVALID_ID }
    }

    fun enqueueDownload(): Long {
        val existing = currentDownloadId()
        if (existing != null) {
            val snapshot = query(existing)
            if (snapshot.state in setOf(DownloadSnapshot.State.QUEUED, DownloadSnapshot.State.RUNNING, DownloadSnapshot.State.PAUSED)) {
                return existing
            }
        }

        val request = DownloadManager.Request(Uri.parse(MODEL_URL))
            .setTitle("SpaceDrive local AI model")
            .setDescription("Qwen3 0.6B · 343 MB · Apache 2.0")
            .setMimeType("application/octet-stream")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedNetworkTypes(
                DownloadManager.Request.NETWORK_WIFI or DownloadManager.Request.NETWORK_MOBILE
            )
            .setDestinationInExternalFilesDir(
                appContext,
                Environment.DIRECTORY_DOWNLOADS,
                MODEL_FILE_NAME
            )

        val id = downloadManager.enqueue(request)
        preferences.edit().putLong(KEY_DOWNLOAD_ID, id).apply()
        return id
    }

    fun query(id: Long): DownloadSnapshot {
        val cursor = downloadManager.query(DownloadManager.Query().setFilterById(id))
        cursor.use {
            if (!it.moveToFirst()) {
                return DownloadSnapshot(id, DownloadSnapshot.State.MISSING, 0L, 0L, "Download record not found.")
            }
            val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val downloaded = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            return when (status) {
                DownloadManager.STATUS_PENDING -> DownloadSnapshot(id, DownloadSnapshot.State.QUEUED, downloaded, total)
                DownloadManager.STATUS_RUNNING -> DownloadSnapshot(id, DownloadSnapshot.State.RUNNING, downloaded, total)
                DownloadManager.STATUS_PAUSED -> DownloadSnapshot(id, DownloadSnapshot.State.PAUSED, downloaded, total)
                DownloadManager.STATUS_SUCCESSFUL -> DownloadSnapshot(id, DownloadSnapshot.State.SUCCESSFUL, downloaded, total)
                DownloadManager.STATUS_FAILED -> {
                    val reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    DownloadSnapshot(id, DownloadSnapshot.State.FAILED, downloaded, total, "Android download failed (reason " + reason + ").")
                }
                else -> DownloadSnapshot(id, DownloadSnapshot.State.MISSING, downloaded, total, "Unknown download state.")
            }
        }
    }

    suspend fun verifyAndInstall(id: Long): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val snapshot = query(id)
            check(snapshot.state == DownloadSnapshot.State.SUCCESSFUL) { "The download has not completed." }

            val externalDirectory = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: error("App-specific download storage is unavailable.")
            val downloadedFile = File(externalDirectory, MODEL_FILE_NAME)
            check(downloadedFile.isFile) { "Downloaded model file is missing." }
            check(downloadedFile.length() == snapshot.totalBytes && snapshot.totalBytes > MINIMUM_BYTES) {
                "Downloaded model size does not match Android's download record."
            }

            val actualHash = sha256(downloadedFile)
            check(actualHash.equals(EXPECTED_SHA256, ignoreCase = true)) {
                "Model checksum mismatch. The file was rejected and will not be loaded."
            }

            val destinationDirectory = File(appContext.filesDir, "models")
            check(destinationDirectory.exists() || destinationDirectory.mkdirs()) { "Cannot create private model storage." }
            val destination = File(destinationDirectory, MODEL_FILE_NAME)
            downloadedFile.copyTo(destination, overwrite = true)

            val copiedHash = sha256(destination)
            check(copiedHash.equals(EXPECTED_SHA256, ignoreCase = true)) {
                destination.delete()
                "Private model copy failed checksum verification."
            }
            downloadedFile.delete()
            preferences.edit().remove(KEY_DOWNLOAD_ID).apply()
            destination
        }
    }

    fun cancelDownload(id: Long) {
        downloadManager.remove(id)
        val externalDirectory = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        File(externalDirectory, MODEL_FILE_NAME).delete()
        preferences.edit().remove(KEY_DOWNLOAD_ID).apply()
    }

    /**
     * Imports an existing file selected through Android's Storage Access Framework.
     * Only the exact supported Qwen3 artifact is accepted; no broad storage
     * permission is needed and files are copied into app-private storage.
     */
    suspend fun importModel(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val directory = File(appContext.filesDir, "models")
            check(directory.exists() || directory.mkdirs()) { "Cannot create private model storage." }
            val staging = File(directory, MODEL_FILE_NAME + ".importing")
            val destination = installedModelFile()
            val backup = File(directory, MODEL_FILE_NAME + ".previous")
            staging.delete()
            backup.delete()

            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                val source = appContext.contentResolver.openInputStream(uri)
                    ?: error("Android could not open the selected model file.")
                source.use { input ->
                    FileOutputStream(staging).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            check(total <= MAXIMUM_BYTES) {
                                "The selected file is larger than the supported Qwen3 model artifact."
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                        }
                        output.fd.sync()
                    }
                }

                check(total >= MINIMUM_BYTES) {
                    "The selected file is too small to be the Qwen3 0.6B model."
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                check(hash.equals(EXPECTED_SHA256, ignoreCase = true)) {
                    "This is not the supported verified Qwen3 INT4 model. The file was rejected."
                }

                if (destination.exists()) {
                    check(destination.renameTo(backup)) {
                        "The existing model could not be safely backed up."
                    }
                }
                if (!staging.renameTo(destination)) {
                    if (backup.exists()) backup.renameTo(destination)
                    error("The verified model could not be moved into private storage.")
                }
                backup.delete()
                preferences.edit().remove(KEY_DOWNLOAD_ID).apply()
                destination
            } finally {
                staging.delete()
            }
        }
    }

    suspend fun verifyInstalledModel(): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val file = installedModelFile()
            check(file.isFile && file.length() > MINIMUM_BYTES) { "The local model is not installed." }
            check(sha256(file).equals(EXPECTED_SHA256, ignoreCase = true)) {
                file.delete()
                "Installed model checksum failed. Download it again."
            }
            file
        }
    }

    fun removeInstalledModel() {
        installedModelFile().delete()
        currentDownloadId()?.let { cancelDownload(it) }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MODEL_NAME = "Qwen3 0.6B · INT4"
        const val MODEL_FILE_NAME = "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm"
        const val MODEL_URL = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm"
        const val EXPECTED_SHA256 = "bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0"
        private const val KEY_DOWNLOAD_ID = "download_id"
        private const val INVALID_ID = -1L
        private const val MINIMUM_BYTES = 300L * 1024L * 1024L
        private const val MAXIMUM_BYTES = 600L * 1024L * 1024L
    }
}
