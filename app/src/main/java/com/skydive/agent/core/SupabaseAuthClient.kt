package com.skydive.agent.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import kotlinx.coroutines.CancellationException
import javax.net.ssl.HttpsURLConnection
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class SupabaseAccountSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val email: String,
    val expiresAtMs: Long,
    val deviceSessionId: String? = null,
    val deviceProof: String? = null,
    val deviceSessionExpiresAtMs: Long? = null
)

data class SupabaseDeviceSession(
    val id: String,
    val proof: String,
    val expiresAtMs: Long
)

data class SupabaseSyncKeyEnvelope(
    val userId: String,
    val keyVersion: Int,
    val kdfAlgorithm: String,
    val kdfIterations: Int,
    val salt: String,
    val nonce: String,
    val wrappedKey: String
)

data class SupabaseSyncItem(
    val entityType: String,
    val entityId: String,
    val version: Long,
    val ciphertext: String,
    val payloadSha256: String,
    val deleted: Boolean,
    val updatedAtMs: Long
)

data class SupabaseSyncWriteResult(
    val status: String,
    val version: Long?,
    val serverVersion: Long?
)

data class SupabaseSyncConflict(
    val id: String,
    val entityType: String,
    val entityId: String,
    val expectedVersion: Long,
    val actualVersion: Long,
    val localCiphertext: String,
    val createdAt: String
)

data class SupabaseAuthResult(
    val session: SupabaseAccountSession?,
    val confirmationRequired: Boolean
)

data class SupabaseDevice(
    val id: String,
    val displayName: String,
    val platform: String,
    val lastSeenAt: String?,
    val revokedAt: String?,
    val createdAt: String?
)

internal object SupabaseEndpointRules {
    fun baseUrl(value: String): String {
        val uri = runCatching { URI(value.trim()) }.getOrNull()
        require(
            uri != null &&
                uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null &&
                uri.rawQuery == null &&
                uri.rawFragment == null &&
                (uri.path.isNullOrEmpty() || uri.path == "/")
        ) {
            "SpaceDrive Supabase must use its HTTPS project URL without credentials, paths or query parameters."
        }
        return URI("https", null, uri.host, uri.port, "", null, null)
            .toASCIIString()
            .trimEnd('/')
    }

    fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun newDeviceProof(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun validateEmail(value: String): String? = when {
        value.trim().length > 254 -> "The email address is too long."
        !value.trim().matches(Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) ->
            "Enter a valid email address."
        else -> null
    }

    fun validatePublicAnonKey(value: String) {
        require(value.isNotBlank()) { "The Supabase public anon/publishable key is missing." }
        require(!value.startsWith("sb_secret_", ignoreCase = true)) {
            "A Supabase secret key must never be embedded in the Android app."
        }
        val parts = value.split('.')
        if (parts.size == 3) {
            val payload = runCatching {
                String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
            }.getOrNull()
            val role = payload?.let { runCatching { JSONObject(it).optString("role") }.getOrNull() }
            require(role != "service_role") {
                "A Supabase service-role key must never be embedded in the Android app."
            }
        }
    }
}

/**
 * Supabase Auth and per-user device registry client.
 *
 * The Supabase anon key is a public client key protected by RLS. A service-role
 * key is never accepted or embedded in this Android application.
 */
class SupabaseAuthClient(
    projectUrl: String,
    private val anonKey: String
) {
    private val baseUrl = if (projectUrl.isBlank()) "" else SupabaseEndpointRules.baseUrl(projectUrl)

    init {
        if (anonKey.isNotBlank()) SupabaseEndpointRules.validatePublicAnonKey(anonKey)
    }

    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && anonKey.isNotBlank()

    fun newDeviceProof(): String = SupabaseEndpointRules.newDeviceProof()

    suspend fun signUp(email: String, password: String): Result<SupabaseAuthResult> {
        val valid = validateCredentials(email, password)
        if (valid != null) return Result.failure(IllegalArgumentException(valid))
        return request(
            method = "POST",
            path = "/auth/v1/signup",
            body = JSONObject().put("email", email.trim()).put("password", password)
        ).mapCatching { payload ->
            val accessToken = payload.optString("access_token")
            if (accessToken.isBlank()) {
                SupabaseAuthResult(session = null, confirmationRequired = true)
            } else {
                SupabaseAuthResult(session = parseSession(payload), confirmationRequired = false)
            }
        }
    }

    suspend fun signIn(email: String, password: String): Result<SupabaseAccountSession> {
        val valid = validateCredentials(email, password)
        if (valid != null) return Result.failure(IllegalArgumentException(valid))
        return request(
            method = "POST",
            path = "/auth/v1/token?grant_type=password",
            body = JSONObject().put("email", email.trim()).put("password", password)
        ).mapCatching { parseSession(it) }
    }

    suspend fun refresh(session: SupabaseAccountSession): Result<SupabaseAccountSession> {
        if (session.refreshToken.isBlank()) {
            return Result.failure(IllegalArgumentException("The saved account refresh token is missing."))
        }
        return request(
            method = "POST",
            path = "/auth/v1/token?grant_type=refresh_token",
            body = JSONObject().put("refresh_token", session.refreshToken)
        ).mapCatching { parseSession(it, session) }
    }

    suspend fun requestPasswordRecovery(email: String): Result<Unit> {
        val validEmail = SupabaseEndpointRules.validateEmail(email)
        if (validEmail != null) return Result.failure(IllegalArgumentException(validEmail))
        if (!isConfigured) {
            return Result.failure(
                IllegalStateException("SpaceDrive account services are not configured yet.")
            )
        }
        return request(
            method = "POST",
            path = "/auth/v1/recover",
            body = JSONObject().put("email", email.trim())
        ).map { Unit }
    }

    suspend fun signOut(session: SupabaseAccountSession): Result<Unit> =
        request(
            method = "POST",
            path = "/auth/v1/logout",
            accessToken = session.accessToken
        ).map { Unit }

    suspend fun registerDevice(
        session: SupabaseAccountSession,
        deviceFingerprintHash: String,
        displayName: String,
        appVersion: String
    ): Result<SupabaseDevice> {
        if (!Regex("^[0-9a-f]{64}$").matches(deviceFingerprintHash)) {
            return Result.failure(IllegalArgumentException("The device fingerprint is invalid."))
        }
        return request(
            method = "POST",
            path = "/rest/v1/rpc/spacedrive_register_device",
            body = JSONObject()
                .put("p_device_fingerprint_hash", deviceFingerprintHash)
                .put("p_display_name", displayName.take(80))
                .put("p_app_version", appVersion.take(40)),
            accessToken = session.accessToken
        ).mapCatching { payload ->
            parseDevice(payload)
        }
    }

    suspend fun openDeviceSession(
        session: SupabaseAccountSession,
        deviceId: String,
        deviceProof: String
    ): Result<SupabaseDeviceSession> {
        if (!Regex("^[0-9a-f]{64}$").matches(deviceProof)) {
            return Result.failure(IllegalArgumentException("The device proof is invalid."))
        }
        return request(
            method = "POST",
            path = "/rest/v1/rpc/spacedrive_open_device_session",
            body = JSONObject()
                .put("p_device_id", deviceId)
                .put("p_device_proof", deviceProof),
            accessToken = session.accessToken
        ).mapCatching { payload ->
            val id = payload.getString("id")
            val expiresAt = Instant.parse(payload.getString("expires_at")).toEpochMilli()
            require(id.isNotBlank() && expiresAt > System.currentTimeMillis()) {
                "SpaceDrive returned an invalid device session."
            }
            SupabaseDeviceSession(id, deviceProof, expiresAt)
        }
    }

    suspend fun listDevices(
        session: SupabaseAccountSession,
        deviceSession: SupabaseDeviceSession
    ): Result<List<SupabaseDevice>> =
        request(
            method = "GET",
            path = "/rest/v1/spacedrive_devices?select=id,display_name,platform,last_seen_at,revoked_at,created_at" +
                "&user_id=eq." + queryEncode(session.userId) + "&order=last_seen_at.desc",
            accessToken = session.accessToken,
            deviceSessionId = deviceSession.id,
            deviceProof = deviceSession.proof,
            acceptArray = true
        ).mapCatching { payload ->
            val rows = payload.optJSONArray("items") ?: JSONArray()
            (0 until rows.length()).map { parseDevice(rows.getJSONObject(it)) }
        }

    suspend fun getSyncKeyEnvelope(
        session: SupabaseAccountSession,
        deviceSession: SupabaseDeviceSession
    ): Result<SupabaseSyncKeyEnvelope?> =
        request(
            method = "GET",
            path = "/rest/v1/spacedrive_user_key_envelopes?select=user_id,key_version,kdf_algorithm,kdf_iterations,salt,nonce,wrapped_key" +
                "&user_id=eq." + queryEncode(session.userId) + "&limit=1",
            accessToken = session.accessToken,
            deviceSessionId = deviceSession.id,
            deviceProof = deviceSession.proof,
            acceptArray = true
        ).mapCatching { payload ->
            val rows = payload.optJSONArray("items") ?: JSONArray()
            if (rows.length() == 0) {
                null
            } else {
                val row = rows.getJSONObject(0)
                SupabaseSyncKeyEnvelope(
                    userId = row.getString("user_id"),
                    keyVersion = row.getInt("key_version"),
                    kdfAlgorithm = row.getString("kdf_algorithm"),
                    kdfIterations = row.getInt("kdf_iterations"),
                    salt = row.getString("salt"),
                    nonce = row.getString("nonce"),
                    wrappedKey = row.getString("wrapped_key")
                )
            }
        }

    suspend fun createSyncKeyEnvelope(
        session: SupabaseAccountSession,
        deviceSession: SupabaseDeviceSession,
        envelope: SupabaseSyncKeyEnvelope
    ): Result<Unit> =
        request(
            method = "POST",
            path = "/rest/v1/spacedrive_user_key_envelopes",
            body = JSONObject()
                .put("user_id", session.userId)
                .put("key_version", envelope.keyVersion)
                .put("kdf_algorithm", envelope.kdfAlgorithm)
                .put("kdf_iterations", envelope.kdfIterations)
                .put("salt", envelope.salt)
                .put("nonce", envelope.nonce)
                .put("wrapped_key", envelope.wrappedKey),
            accessToken = session.accessToken,
            deviceSessionId = deviceSession.id,
            deviceProof = deviceSession.proof,
            prefer = "return=minimal"
        ).map { Unit }

    suspend fun writeSyncItem(
        session: SupabaseAccountSession,
        deviceSession: SupabaseDeviceSession,
        deviceId: String,
        entityType: String,
        entityId: String,
        expectedVersion: Long,
        ciphertext: String,
        payloadSha256: String,
        deleted: Boolean
    ): Result<SupabaseSyncWriteResult> {
        if (!Regex("^[0-9a-f]{64}$").matches(payloadSha256)) {
            return Result.failure(IllegalArgumentException("The sync payload digest is invalid."))
        }
        return request(
            method = "POST",
            path = "/rest/v1/rpc/spacedrive_sync_write",
            body = JSONObject()
                .put("p_device_id", deviceId)
                .put("p_entity_type", entityType)
                .put("p_entity_id", entityId)
                .put("p_expected_version", expectedVersion)
                .put("p_ciphertext", ciphertext)
                .put("p_payload_sha256", payloadSha256)
                .put("p_deleted", deleted),
            accessToken = session.accessToken,
            deviceSessionId = deviceSession.id,
            deviceProof = deviceSession.proof
        ).mapCatching { payload ->
            val status = payload.optString("status")
            require(status in setOf("applied", "conflict")) {
                "SpaceDrive returned an unknown sync-write result."
            }
            SupabaseSyncWriteResult(
                status = status,
                version = payload.optLong("version").takeIf { it > 0 },
                serverVersion = payload.optLong("server_version").takeIf { it >= 0 }
            )
        }
    }

    suspend fun listSyncItems(
        session: SupabaseAccountSession,
        deviceSession: SupabaseDeviceSession
    ): Result<List<SupabaseSyncItem>> = runCatching {
        val allItems = mutableListOf<SupabaseSyncItem>()
        val pageSize = 500
        var offset = 0
        while (true) {
            val payload = request(
                method = "GET",
                path = "/rest/v1/spacedrive_sync_items?select=entity_type,entity_id,version,ciphertext,payload_sha256,deleted_at,updated_at" +
                    "&order=updated_at.asc,entity_type.asc,entity_id.asc&limit=$pageSize&offset=$offset",
                accessToken = session.accessToken,
                deviceSessionId = deviceSession.id,
                deviceProof = deviceSession.proof,
                acceptArray = true
            ).getOrThrow()
            val rows = payload.optJSONArray("items") ?: JSONArray()
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                allItems += SupabaseSyncItem(
                    entityType = row.getString("entity_type"),
                    entityId = row.getString("entity_id"),
                    version = row.getLong("version"),
                    ciphertext = row.getString("ciphertext"),
                    payloadSha256 = row.getString("payload_sha256"),
                    deleted = !row.isNull("deleted_at"),
                    updatedAtMs = Instant.parse(row.getString("updated_at")).toEpochMilli()
                )
            }
            if (rows.length() < pageSize) break
            offset += pageSize
            require(offset <= 1_000_000) { "The SpaceDrive sync result exceeded the supported pagination limit." }
        }
        allItems
    }

    suspend fun listPendingSyncConflicts(
        session: SupabaseAccountSession,
        deviceSession: SupabaseDeviceSession
    ): Result<List<SupabaseSyncConflict>> =
        request(
            method = "GET",
            path = "/rest/v1/spacedrive_sync_conflicts?select=id,entity_type,entity_id,expected_version,actual_version,local_ciphertext,created_at" +
                "&status=eq.pending&order=created_at.desc&limit=100",
            accessToken = session.accessToken,
            deviceSessionId = deviceSession.id,
            deviceProof = deviceSession.proof,
            acceptArray = true
        ).mapCatching { payload ->
            val rows = payload.optJSONArray("items") ?: JSONArray()
            (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                SupabaseSyncConflict(
                    id = row.getString("id"),
                    entityType = row.getString("entity_type"),
                    entityId = row.getString("entity_id"),
                    expectedVersion = row.getLong("expected_version"),
                    actualVersion = row.getLong("actual_version"),
                    localCiphertext = row.getString("local_ciphertext"),
                    createdAt = row.getString("created_at")
                )
            }
        }

    suspend fun resolveSyncConflict(
        session: SupabaseAccountSession,
        deviceSession: SupabaseDeviceSession,
        conflictId: String,
        resolution: String,
        mergedCiphertext: String? = null,
        payloadSha256: String? = null,
        deleted: Boolean = false
    ): Result<Unit> {
        require(resolution in setOf("keep_local", "keep_remote", "merged")) {
            "Choose a supported sync conflict resolution."
        }
        if (resolution != "keep_remote" && !Regex("^[0-9a-f]{64}$").matches(payloadSha256.orEmpty())) {
            return Result.failure(IllegalArgumentException("A valid encrypted payload digest is required."))
        }
        return request(
            method = "POST",
            path = "/rest/v1/rpc/spacedrive_sync_resolve",
            body = JSONObject()
                .put("p_conflict_id", conflictId)
                .put("p_resolution", resolution)
                .put("p_merged_ciphertext", mergedCiphertext)
                .put("p_payload_sha256", payloadSha256)
                .put("p_deleted", deleted),
            accessToken = session.accessToken,
            deviceSessionId = deviceSession.id,
            deviceProof = deviceSession.proof
        ).map { Unit }
    }

    suspend fun closeDeviceSession(
        session: SupabaseAccountSession,
        deviceSession: SupabaseDeviceSession
    ): Result<Unit> =
        request(
            method = "POST",
            path = "/rest/v1/rpc/spacedrive_close_device_session",
            body = JSONObject().put("p_session_id", deviceSession.id),
            accessToken = session.accessToken,
            deviceSessionId = deviceSession.id,
            deviceProof = deviceSession.proof
        ).map { Unit }

    suspend fun revokeDevice(
        session: SupabaseAccountSession,
        deviceId: String,
        deviceSession: SupabaseDeviceSession
    ): Result<Unit> =
        request(
            method = "POST",
            path = "/rest/v1/rpc/spacedrive_revoke_device",
            body = JSONObject().put("p_device_id", deviceId),
            accessToken = session.accessToken,
            deviceSessionId = deviceSession.id,
            deviceProof = deviceSession.proof
        ).map { Unit }

    private fun parseSession(
        payload: JSONObject,
        previous: SupabaseAccountSession? = null
    ): SupabaseAccountSession {
        val user = payload.optJSONObject("user") ?: JSONObject()
        val accessToken = payload.optString("access_token")
        val refreshToken = payload.optString("refresh_token")
        val userId = user.optString("id").ifBlank { previous?.userId.orEmpty() }
        val email = user.optString("email").ifBlank { previous?.email.orEmpty() }
        val expiresAtSeconds = payload.optLong("expires_at", 0L)
        val expiresInSeconds = payload.optLong("expires_in", 3600L)
        val expiresAtMs = if (expiresAtSeconds > 0L) {
            expiresAtSeconds * 1000L
        } else {
            System.currentTimeMillis() + expiresInSeconds * 1000L
        }
        require(accessToken.length in 20..8192) { "Supabase returned an invalid access token." }
        require(refreshToken.length in 20..8192) { "Supabase returned an invalid refresh token." }
        require(userId.isNotBlank()) { "Supabase did not identify the signed-in account." }
        require(expiresAtMs > System.currentTimeMillis()) { "Supabase returned an expired session." }
        return SupabaseAccountSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            userId = userId,
            email = email,
            expiresAtMs = expiresAtMs,
            deviceSessionId = previous?.deviceSessionId,
            deviceProof = previous?.deviceProof,
            deviceSessionExpiresAtMs = previous?.deviceSessionExpiresAtMs
        )
    }

    private fun parseDevice(row: JSONObject) = SupabaseDevice(
        id = row.getString("id"),
        displayName = row.optString("display_name"),
        platform = row.optString("platform", "android"),
        lastSeenAt = row.optString("last_seen_at").takeIf { it.isNotBlank() && it != "null" },
        revokedAt = row.optString("revoked_at").takeIf { it.isNotBlank() && it != "null" },
        createdAt = row.optString("created_at").takeIf { it.isNotBlank() && it != "null" }
    )

    private fun validateCredentials(email: String, password: String): String? {
        val emailError = SupabaseEndpointRules.validateEmail(email)
        return when {
            !isConfigured -> "SpaceDrive account services are not configured yet."
            emailError != null -> emailError
            password.length < 8 -> "Use a password with at least 8 characters."
            password.length > 128 -> "The password is too long."
            else -> null
        }
    }

    private suspend fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        accessToken: String? = null,
        prefer: String? = null,
        deviceSessionId: String? = null,
        deviceProof: String? = null,
        acceptArray: Boolean = false
    ): Result<JSONObject> {
        if (!isConfigured) {
            return Result.failure(IllegalStateException("SpaceDrive account services are not configured yet."))
        }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            var connection: HttpsURLConnection? = null
            try {
                require(path.startsWith("/") && !path.startsWith("//")) {
                    "Invalid SpaceDrive account API route."
                }
                connection = URL(baseUrl + path).openConnection() as? HttpsURLConnection
                    ?: throw IllegalStateException("SpaceDrive account services require HTTPS.")
                connection.instanceFollowRedirects = false
                connection.requestMethod = method
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("apikey", anonKey)
                connection.setRequestProperty("Cache-Control", "no-store")
                if (accessToken != null) {
                    connection.setRequestProperty("Authorization", "Bearer $accessToken")
                }
                require((deviceSessionId == null) == (deviceProof == null)) {
                    "Both SpaceDrive device-session headers must be supplied together."
                }
                if (deviceSessionId != null && deviceProof != null) {
                    connection.setRequestProperty("x-spacedrive-device-session", deviceSessionId)
                    connection.setRequestProperty("x-spacedrive-device-proof", deviceProof)
                }
                if (prefer != null) connection.setRequestProperty("Prefer", prefer)
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    val bytes = body.toString().toByteArray(Charsets.UTF_8)
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { it.write(bytes) }
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val error = runCatching { JSONObject(text) }.getOrNull()
                    val message = error?.optString("msg")
                        ?.takeIf { it.isNotBlank() }
                        ?: error?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: error?.optString("error_description")?.takeIf { it.isNotBlank() }
                        ?: "SpaceDrive account request failed (HTTP $code)."
                    throw IllegalStateException(message.take(240))
                }
                val result = JSONObject()
                if (acceptArray && text.isNotBlank()) {
                    result.put("items", JSONArray(text))
                } else if (text.isNotBlank()) {
                    val parsed = JSONObject(text)
                    val keys = parsed.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        result.put(key, parsed.get(key))
                    }
                }
                Result.success(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun queryEncode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())
}
