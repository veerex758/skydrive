package com.skydive.agent.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

/**
 * Calls the SpaceDrive cloud gateway. The access token is supplied from encrypted
 * local settings and is never compiled into the APK or written to logs.
 *
 * The gateway returns a JSON string in "plan"; PlanParser still validates every
 * returned capability and argument on-device before the user can approve anything.
 */
enum class CodeRunLanguage(val apiValue: String, val entrypoint: String) {
    JAVASCRIPT("javascript", "main.mjs"),
    PYTHON("python", "main.py")
}

data class CodeWorkspaceFile(val path: String, val content: String)

data class CloudCodeRunResult(
    val runId: String,
    val status: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val outputTruncated: Boolean,
    val durationMs: Long
)

interface CloudPlanService {
    suspend fun isConfigured(): Boolean
    fun hasValidatedInternet(): Boolean
    suspend fun createPlan(request: String): Result<TaskPlan>
}

class CloudTaskPlanner(
    context: Context,
    private val endpoint: String,
    private val hasCredentialsProvider: suspend () -> Boolean,
    private val accessTokenProvider: suspend () -> String?
) : CloudPlanService {
    private val appContext = context.applicationContext
    private val codeConnectionLock = Any()
    @Volatile private var activeCodeConnection: HttpsURLConnection? = null

    fun cancelActiveCodeRun() {
        synchronized(codeConnectionLock) {
            activeCodeConnection?.disconnect()
        }
    }

    suspend fun runApprovedCode(
        language: CodeRunLanguage,
        entrypoint: String,
        files: List<CodeWorkspaceFile>
    ): Result<CloudCodeRunResult> = withContext(Dispatchers.IO) {
        var connection: HttpsURLConnection? = null
        try {
            require(files.isNotEmpty() && files.size <= MAX_CODE_FILES) {
                "A coding workspace must contain between 1 and 20 files."
            }
            require(entrypoint == language.entrypoint) {
                "The selected entry point does not match the chosen runtime."
            }
            val seen = mutableSetOf<String>()
            var totalBytes = 0
            files.forEach { file ->
                require(file.path.matches(Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$"))) {
                    "Use simple, safe filenames without folders or hidden files."
                }
                val canonicalName = file.path.lowercase(Locale.ROOT)
                require(canonicalName !in seen) { "Workspace filenames must be unique." }
                seen += canonicalName
                require(file.content.none { it.code == 0 }) { "Workspace files cannot contain NUL characters." }
                val bytes = file.content.toByteArray(Charsets.UTF_8).size
                require(bytes <= MAX_CODE_FILE_BYTES) { "Each workspace file is limited to 16 KiB." }
                totalBytes += bytes
                require(totalBytes <= MAX_CODE_TOTAL_BYTES) { "The workspace is limited to 80 KiB." }
            }
            require(seen.contains(entrypoint.lowercase(Locale.ROOT))) {
                "The selected entry point is missing from the workspace."
            }

            currentCoroutineContext().ensureActive()
            val token = accessTokenProvider()?.trim()
            currentCoroutineContext().ensureActive()
            require(!token.isNullOrBlank()) {
                "Pair this phone to SpaceDrive cloud services before running code."
            }
            val runEndpoint = CloudAuthEndpoints.codingRunForPlanEndpoint(endpoint)
            connection = URL(runEndpoint).openConnection() as? HttpsURLConnection
                ?: throw IllegalStateException("The code runner requires HTTPS.")
            currentCoroutineContext().ensureActive()
            synchronized(codeConnectionLock) {
                check(activeCodeConnection == null) { "A coding run is already active." }
                activeCodeConnection = connection
            }
            connection.instanceFollowRedirects = false
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = CODE_RUN_READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Cache-Control", "no-store")
            connection.setRequestProperty("Connection", "close")

            val fileArray = JSONArray()
            files.forEach { file ->
                fileArray.put(JSONObject().put("path", file.path).put("content", file.content))
            }
            val payload = JSONObject()
                .put("schema", "spacedrive.code-run.v1")
                .put("approved", true)
                .put("language", language.apiValue)
                .put("entrypoint", entrypoint)
                .put("files", fileArray)
                .toString()
                .toByteArray(Charsets.UTF_8)
            require(payload.size <= MAX_CODE_REQUEST_BYTES) {
                "The complete coding request exceeds 112 KiB."
            }
            connection.setFixedLengthStreamingMode(payload.size)
            currentCoroutineContext().ensureActive()
            connection.outputStream.use { it.write(payload) }

            currentCoroutineContext().ensureActive()
            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_CODE_RESPONSE_BYTES) {
                        "The coding service response exceeded the allowed size."
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            }.orEmpty()

            val response = runCatching { JSONObject(responseText) }.getOrNull()
            if (statusCode !in 200..299) {
                val message = response?.optJSONObject("error")?.optString("message").orEmpty()
                throw IllegalStateException(
                    message.ifBlank {
                        when (statusCode) {
                            401, 403 -> "Cloud coding permission was rejected. Pair this phone again."
                            409 -> "A coding run is already active on this device."
                            413 -> "The coding workspace is larger than the allowed limit."
                            429 -> "This device has reached its coding-run limit."
                            503 -> "The isolated coding service is not enabled on the cloud gateway."
                            in 500..599 -> "The isolated coding service is temporarily unavailable."
                            else -> "Coding request failed (HTTP $statusCode)."
                        }
                    }
                )
            }

            val body = response ?: throw IllegalStateException("The coding service returned an invalid response.")
            val runId = body.optString("run_id")
            val runStatus = body.optString("status")
            val exitCode = body.optInt("exit_code", -1)
            val duration = body.optLong("duration_ms", -1L)
            require(runId.matches(Regex("^[0-9a-f-]{36}$", RegexOption.IGNORE_CASE))) {
                "The coding service returned an invalid run reference."
            }
            require(runStatus == "completed" || runStatus == "failed") {
                "The coding service returned an unknown run status."
            }
            require(exitCode in 0..255 && duration >= 0) {
                "The coding service returned an invalid execution result."
            }
            Result.success(
                CloudCodeRunResult(
                    runId = runId,
                    status = runStatus,
                    exitCode = exitCode,
                    stdout = body.optString("stdout").take(MAX_CODE_OUTPUT_CHARS),
                    stderr = body.optString("stderr").take(MAX_CODE_OUTPUT_CHARS),
                    outputTruncated = body.optBoolean("output_truncated", false),
                    durationMs = duration
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        } finally {
            synchronized(codeConnectionLock) {
                if (activeCodeConnection === connection) activeCodeConnection = null
            }
            connection?.disconnect()
        }
    }

    override suspend fun isConfigured(): Boolean {
        if (endpoint.isBlank()) return false
        val parsed = Uri.parse(endpoint)
        if (parsed.scheme != "https" || parsed.host.isNullOrBlank() || parsed.userInfo != null) {
            return false
        }
        return hasCredentialsProvider()
    }

    override fun hasValidatedInternet(): Boolean = try {
        val manager = appContext.getSystemService(ConnectivityManager::class.java)
        val network = manager?.activeNetwork
        val capabilities = if (manager != null && network != null) {
            manager.getNetworkCapabilities(network)
        } else null
        capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: SecurityException) {
        false
    }

    /**
     * No-cost diagnostic: checks the deployed gateway and its Redis connection.
     * It does not enroll a device or send a prompt to the upstream AI provider.
     */
    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        var connection: HttpsURLConnection? = null
        try {
            val healthEndpoint = CloudAuthEndpoints.healthForPlanEndpoint(endpoint)
            connection = URL(healthEndpoint).openConnection() as? HttpsURLConnection
                ?: error("The SpaceDrive cloud health endpoint does not support HTTPS.")
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = HEALTH_READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-store")

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= HEALTH_RESPONSE_BYTES) {
                        "The cloud health response exceeded the allowed size."
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            }.orEmpty()

            if (status !in 200..299) {
                val message = runCatching {
                    JSONObject(responseText).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty()
                throw IllegalStateException(
                    message.ifBlank { "SpaceDrive cloud health check failed (HTTP " + status + ")." }
                )
            }

            val payload = JSONObject(responseText)
            require(payload.optString("status") == "ready") {
                "SpaceDrive cloud gateway did not report readiness."
            }
            Result.success(
                "Connected. HTTPS gateway, server configuration and Redis health check passed. " +
                    "No AI prompt was sent; provider generation was not tested."
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        } finally {
            connection?.disconnect()
        }
    }

    override suspend fun createPlan(request: String): Result<TaskPlan> = withContext(Dispatchers.IO) {
        var connection: HttpsURLConnection? = null
        try {
            val cleanRequest = request.trim()
            require(cleanRequest.isNotBlank() && cleanRequest.length <= MAX_REQUEST_CHARS) {
                "Task requests are limited to 4,000 characters."
            }
            val token = accessTokenProvider()?.trim()
            require(!token.isNullOrBlank()) { "Cloud AI is not connected. Add a valid SpaceDrive cloud access token in Settings." }
            val parsedEndpoint = Uri.parse(endpoint)
            require(parsedEndpoint.scheme == "https" && !parsedEndpoint.host.isNullOrBlank()) {
                "The SpaceDrive cloud endpoint must use HTTPS."
            }

            connection = URL(endpoint).openConnection() as? HttpsURLConnection
                ?: throw IllegalStateException("The cloud endpoint does not support HTTPS.")
            connection.instanceFollowRedirects = false
            connection.requestMethod = "POST"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Cache-Control", "no-store")

            val payload = JSONObject()
                .put("request", cleanRequest)
                .put("schema", "spacedrive.task-plan.v1")
                .toString()
                .toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_RESPONSE_BYTES) { "Cloud response exceeded the allowed size." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            }.orEmpty()

            if (status !in 200..299) {
                throw IllegalStateException(
                    when (status) {
                        401, 403 -> "Cloud access was rejected. Check your SpaceDrive cloud token."
                        429 -> "Cloud AI is busy. Please try again shortly."
                        in 500..599 -> "SpaceDrive cloud AI is temporarily unavailable."
                        else -> "Cloud AI request failed (HTTP $status)."
                    }
                )
            }

            val planText = JSONObject(responseText).optString("plan")
            require(planText.isNotBlank()) { "The cloud service returned an empty task plan." }
            Result.success(PlanParser.parse(planText))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        } finally {
            connection?.disconnect()
        }
    }

    private companion object {
        const val MAX_REQUEST_CHARS = 4_000
        const val MAX_RESPONSE_BYTES = 64 * 1024
        const val HEALTH_RESPONSE_BYTES = 8 * 1024
        const val CONNECT_TIMEOUT_MS = 10_000
        const val HEALTH_READ_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 45_000
        const val CODE_RUN_READ_TIMEOUT_MS = 55_000
        const val MAX_CODE_FILES = 20
        const val MAX_CODE_FILE_BYTES = 16 * 1024
        const val MAX_CODE_TOTAL_BYTES = 80 * 1024
        const val MAX_CODE_REQUEST_BYTES = 112 * 1024
        const val MAX_CODE_RESPONSE_BYTES = 32 * 1024
        const val MAX_CODE_OUTPUT_CHARS = 8 * 1024
    }
}
