package com.skydive.agent.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Calls the SpaceDrive cloud gateway. The access token is supplied from encrypted
 * local settings and is never compiled into the APK or written to logs.
 *
 * The gateway returns a JSON string in "plan"; PlanParser still validates every
 * returned capability and argument on-device before the user can approve anything.
 */
class CloudTaskPlanner(
    context: Context,
    private val endpoint: String,
    private val hasCredentialsProvider: suspend () -> Boolean,
    private val accessTokenProvider: suspend () -> String?
) {
    private val appContext = context.applicationContext

    suspend fun isConfigured(): Boolean {
        if (endpoint.isBlank()) return false
        val parsed = Uri.parse(endpoint)
        if (parsed.scheme != "https" || parsed.host.isNullOrBlank() || parsed.userInfo != null) {
            return false
        }
        return hasCredentialsProvider()
    }

    fun hasValidatedInternet(): Boolean = try {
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

    suspend fun createPlan(request: String): Result<TaskPlan> = withContext(Dispatchers.IO) {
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
    }
}
