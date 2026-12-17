package com.skydive.agent.core

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class CreatedSyncKeyEnvelope(
    val envelope: SupabaseSyncKeyEnvelope,
    val plaintextSyncKey: ByteArray
)

data class EncryptedSyncPayload(
    val ciphertext: String,
    val payloadSha256: String
)

/**
 * Wraps a random, per-user 256-bit sync key with a user-chosen recovery passphrase.
 *
 * Only the encrypted envelope is sent to Supabase. The passphrase and unwrapped
 * sync key remain on-device. Each device stores its locally-unwrapped sync key
 * via TaskRepository, whose settings values are encrypted with Android Keystore.
 */
object UserSyncKeyCrypto {
    const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    const val KDF_ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val SYNC_KEY_BYTES = 32
    private const val GCM_TAG_BITS = 128
    private const val MIN_PASSPHRASE_CHARS = 12
    private const val MAX_PASSPHRASE_CHARS = 128

    private val random = SecureRandom()

    fun createEnvelope(userId: String, passphrase: String): CreatedSyncKeyEnvelope {
        require(userId.isNotBlank()) { "The SpaceDrive account is missing." }
        validatePassphrase(passphrase)

        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val syncKey = ByteArray(SYNC_KEY_BYTES).also(random::nextBytes)
        val wrappingKey = deriveWrappingKey(passphrase, salt)

        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(wrappingKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            cipher.updateAAD(aad(userId, 1))
            val wrapped = cipher.doFinal(syncKey)

            CreatedSyncKeyEnvelope(
                envelope = SupabaseSyncKeyEnvelope(
                    userId = userId,
                    keyVersion = 1,
                    kdfAlgorithm = KDF_ALGORITHM,
                    kdfIterations = KDF_ITERATIONS,
                    salt = salt.toHex(),
                    nonce = nonce.toHex(),
                    wrappedKey = Base64.getEncoder().encodeToString(wrapped)
                ),
                plaintextSyncKey = syncKey
            )
        } catch (failure: Exception) {
            syncKey.fill(0)
            throw failure
        } finally {
            wrappingKey.fill(0)
        }
    }

    fun unwrapEnvelope(
        expectedUserId: String,
        passphrase: String,
        envelope: SupabaseSyncKeyEnvelope
    ): ByteArray {
        require(expectedUserId.isNotBlank() && envelope.userId == expectedUserId) {
            "This sync-key envelope belongs to a different SpaceDrive account."
        }
        validatePassphrase(passphrase)
        require(envelope.keyVersion > 0) { "The sync-key envelope version is invalid." }
        require(envelope.kdfAlgorithm == KDF_ALGORITHM) { "The sync-key recovery method is not supported." }
        require(envelope.kdfIterations in 300_000..1_200_000) { "The sync-key recovery settings are invalid." }

        val salt = envelope.salt.hexToBytes()
        val nonce = envelope.nonce.hexToBytes()
        require(salt.size == SALT_BYTES) { "The sync-key envelope salt is invalid." }
        require(nonce.size == NONCE_BYTES) { "The sync-key envelope nonce is invalid." }

        val wrapped = try {
            Base64.getDecoder().decode(envelope.wrappedKey)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("The sync-key envelope is malformed.")
        }
        require(wrapped.size == SYNC_KEY_BYTES + GCM_TAG_BITS / 8) {
            "The wrapped sync key has an invalid length."
        }

        val wrappingKey = deriveWrappingKey(passphrase, salt, envelope.kdfIterations)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(wrappingKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            cipher.updateAAD(aad(expectedUserId, envelope.keyVersion))
            val syncKey = cipher.doFinal(wrapped)
            require(syncKey.size == SYNC_KEY_BYTES) {
                syncKey.fill(0)
                "The recovered sync key has an invalid length."
            }
            return syncKey
        } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("The recovery passphrase is incorrect or the sync-key envelope was modified.")
        } finally {
            wrappingKey.fill(0)
        }
    }

    fun encryptPayload(
        syncKey: ByteArray,
        userId: String,
        entityType: String,
        entityId: String,
        plaintext: String
    ): EncryptedSyncPayload {
        validatePayloadContext(syncKey, userId, entityType, entityId)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(syncKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        cipher.updateAAD(payloadAad(userId, entityType, entityId))
        val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val serialized = Base64.getEncoder().encodeToString(nonce + encrypted)
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(serialized.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return EncryptedSyncPayload(serialized, hash)
    }

    fun decryptPayload(
        syncKey: ByteArray,
        userId: String,
        entityType: String,
        entityId: String,
        ciphertext: String
    ): String {
        validatePayloadContext(syncKey, userId, entityType, entityId)
        val decoded = try {
            Base64.getDecoder().decode(ciphertext)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("The encrypted sync payload is malformed.")
        }
        require(decoded.size > NONCE_BYTES + GCM_TAG_BITS / 8) {
            "The encrypted sync payload is truncated."
        }
        val nonce = decoded.copyOfRange(0, NONCE_BYTES)
        val encrypted = decoded.copyOfRange(NONCE_BYTES, decoded.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(syncKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        cipher.updateAAD(payloadAad(userId, entityType, entityId))
        return try {
            String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
        } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("The sync payload failed authentication or belongs to another record.")
        }
    }

    private fun validatePayloadContext(
        syncKey: ByteArray,
        userId: String,
        entityType: String,
        entityId: String
    ) {
        require(syncKey.size == SYNC_KEY_BYTES) { "The user sync key must contain 256 bits." }
        require(userId.isNotBlank() && entityId.isNotBlank()) { "The sync record identity is missing." }
        require(entityType in setOf("task", "note", "preference", "file_reference")) {
            "The sync record type is not supported."
        }
    }

    private fun payloadAad(userId: String, entityType: String, entityId: String): ByteArray =
        "spacedrive-sync-payload-v1:$userId:$entityType:$entityId"
            .toByteArray(StandardCharsets.UTF_8)

    fun validatePassphrase(passphrase: String) {
        require(passphrase.length in MIN_PASSPHRASE_CHARS..MAX_PASSPHRASE_CHARS) {
            "Use a recovery passphrase between 12 and 128 characters. Store it somewhere safe; SpaceDrive cannot recover it."
        }
    }

    private fun deriveWrappingKey(
        passphrase: String,
        salt: ByteArray,
        iterations: Int = KDF_ITERATIONS
    ): ByteArray {
        val passphraseChars = passphrase.toCharArray()
        val spec = PBEKeySpec(passphraseChars, salt, iterations, 256)
        passphraseChars.fill('\u0000')
        return try {
            SecretKeyFactory.getInstance(KDF_ALGORITHM)
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun aad(userId: String, keyVersion: Int): ByteArray =
        "spacedrive-sync-key-v1:$userId:$keyVersion".toByteArray(StandardCharsets.UTF_8)

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray {
        require(length % 2 == 0 && matches(Regex("^[0-9a-f]+$"))) {
            "The sync-key envelope contains invalid hexadecimal data."
        }
        return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
