package com.skydive.agent.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal object PairingCodeRules {
    private val pattern = Regex("^[A-Za-z0-9_-]{32,64}$")

    fun isValid(value: String): Boolean = pattern.matches(value.trim())

    fun validationMessage(value: String): String? {
        val code = value.trim()
        if (code.isEmpty()) return null
        return when {
            code.length < 32 -> "This code is too short. A valid SpaceDrive pairing code has 32–64 characters."
            code.length > 64 -> "This code is too long. A valid SpaceDrive pairing code has 32–64 characters."
            !pattern.matches(code) -> "Use only letters, numbers, hyphens and underscores in the pairing code."
            else -> null
        }
    }
}

data class CloudCredentials(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long,
    val deviceId: String
)

/** Builds auth routes from the already-validated public HTTPS planning endpoint. */
internal object CloudAuthEndpoints {
    private val allowedRoutes = setOf("enroll", "refresh", "revoke")

    fun codingRunForPlanEndpoint(planEndpoint: String): String {
        val parsed = URI(planEndpoint)
        require(
            parsed.scheme.equals("https", ignoreCase = true) &&
                !parsed.host.isNullOrBlank() &&
                parsed.rawUserInfo == null &&
                parsed.rawQuery == null &&
                parsed.rawFragment == null &&
                parsed.path == "/api/v1/plan"
        ) { "The SpaceDrive cloud endpoint must be a validated HTTPS planning endpoint." }
        return URI(
            parsed.scheme,
            null,
            parsed.host,
            parsed.port,
            "/api/v1/coding/run",
            null,
            null
        ).toASCIIString()
    }

    fun healthForPlanEndpoint(planEndpoint: String): String {
        val parsed = URI(planEndpoint)
        require(
            parsed.scheme.equals("https", ignoreCase = true) &&
                !parsed.host.isNullOrBlank() &&
                parsed.rawUserInfo == null &&
                parsed.rawQuery == null &&
                parsed.rawFragment == null &&
                parsed.path == "/api/v1/plan"
        ) { "The SpaceDrive cloud endpoint must be a validated HTTPS planning endpoint." }
        return URI(
            parsed.scheme,
            null,
            parsed.host,
            parsed.port,
            "/api/v1/health",
            null,
            null
        ).toASCIIString()
    }

    fun forPlanEndpoint(planEndpoint: String, route: String): String {
        require(route in allowedRoutes) { "Unsupported cloud authentication route." }
        val parsed = URI(planEndpoint)
        require(
            parsed.scheme.equals("https", ignoreCase = true) &&
                !parsed.host.isNullOrBlank() &&
                parsed.rawUserInfo == null &&
                parsed.rawQuery == null &&
                parsed.rawFragment == null &&
                parsed.path == "/api/v1/plan"
        ) { "The SpaceDrive cloud endpoint must be a validated HTTPS planning endpoint." }

        return URI(
            parsed.scheme,
            null,
            parsed.host,
            parsed.port,
            "/api/v1/auth/" + route,
            null,
            null
        ).toASCIIString()
    }
}

/**
 * Exchanges one-use pairing codes for short-lived access tokens and rotating
 * refresh tokens. The caller stores returned credentials through the encrypted
 * TaskRepository/Android Keystore path; this class never logs tokens.
 */
class CloudAuthClient(private val planEndpoint: String) {
    suspend fun enroll(
        pairingCode: String,
        deviceId: String,
        deviceName: String
    ): Result<CloudCredentials> {
        val code = pairingCode.trim()
        if (!PairingCodeRules.isValid(code)) {
            return Result.failure(IllegalArgumentException("Enter a valid one-time pairing code (32–64 characters)."))
        }
        val payload = JSONObject()
            .put("pairing_code", code)
            .put("device_id", deviceId)
            .put("device_name", deviceName.take(80))
        return post("enroll", payload).mapCatching(::parseCredentials)
    }

    suspend fun refresh(refreshToken: String): Result<CloudCredentials> {
        if (refreshToken.isBlank()) {
            return Result.failure(IllegalArgumentException("The saved cloud refresh token is missing."))
        }
        return post(
            "refresh",
            JSONObject().put("refresh_token", refreshToken)
        ).mapCatching(::parseCredentials)
    }

    suspend fun revoke(refreshToken: String): Result<Unit> {
        if (refreshToken.isBlank()) return Result.success(Unit)
        return post(
            "revoke",
            JSONObject().put("refresh_token", refreshToken)
        ).map { Unit }
    }

    private fun parseCredentials(payload: JSONObject): CloudCredentials {
        val accessToken = payload.optString("access_token")
        val refreshToken = payload.optString("refresh_token")
        val expiresIn = payload.optLong("expires_in", 0L)
        val deviceId = payload.optString("device_id")
        require(accessToken.length in 20..4096) { "The cloud service returned an invalid access token." }
        require(refreshToken.length in 40..256) { "The cloud service returned an invalid refresh token." }
        require(expiresIn in 60L..1800L) { "The cloud service returned an invalid token lifetime." }
        require(deviceId.isNotBlank()) { "The cloud service did not identify this device." }
        return CloudCredentials(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
            deviceId = deviceId
        )
    }

    private suspend fun post(route: String, body: JSONObject): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            var connection: HttpsURLConnection? = null
            try {
                val endpoint = CloudAuthEndpoints.forPlanEndpoint(planEndpoint, route)
                connection = URL(endpoint).openConnection() as? HttpsURLConnection
                    ?: throw IllegalStateException("SpaceDrive cloud authentication requires HTTPS.")
                connection.instanceFollowRedirects = false
                connection.requestMethod = "POST"
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.doOutput = true
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("Cache-Control", "no-store")
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }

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
                        require(total <= MAX_RESPONSE_BYTES) {
                            "The cloud authentication response was too large."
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
                        message.ifBlank {
                            when (status) {
                                401, 403 -> "Cloud authentication was rejected. Generate a new pairing code."
                                429 -> "Too many pairing attempts. Try again later."
                                in 500..599 -> "SpaceDrive cloud authentication is temporarily unavailable."
                                else -> "Cloud authentication failed (HTTP " + status + ")."
                            }
                        }
                    )
                }
                Result.success(JSONObject(responseText))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            } finally {
                connection?.disconnect()
            }
        }

    private companion object {
        const val MAX_RESPONSE_BYTES = 8 * 1024
    }
}
