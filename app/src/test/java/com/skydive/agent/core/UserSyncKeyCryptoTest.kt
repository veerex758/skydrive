package com.skydive.agent.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class UserSyncKeyCryptoTest {
    @Test
    fun wrapsAndRecoversTheSameUserSyncKey() {
        val userId = "00000000-0000-4000-8000-000000000001"
        val created = UserSyncKeyCrypto.createEnvelope(
            userId,
            "a-long-user-chosen-recovery-passphrase"
        )

        assertEquals(userId, created.envelope.userId)
        assertEquals(1, created.envelope.keyVersion)
        assertEquals(UserSyncKeyCrypto.KDF_ALGORITHM, created.envelope.kdfAlgorithm)
        assertEquals(600_000, created.envelope.kdfIterations)

        val recovered = UserSyncKeyCrypto.unwrapEnvelope(
            userId,
            "a-long-user-chosen-recovery-passphrase",
            created.envelope
        )
        try {
            assertArrayEquals(created.plaintextSyncKey, recovered)
        } finally {
            created.plaintextSyncKey.fill(0)
            recovered.fill(0)
        }
    }

    @Test
    fun wrongPassphraseCannotUnwrapTheEnvelope() {
        val created = UserSyncKeyCrypto.createEnvelope(
            "00000000-0000-4000-8000-000000000001",
            "correct-recovery-passphrase-2026"
        )
        assertThrows(IllegalArgumentException::class.java) {
            UserSyncKeyCrypto.unwrapEnvelope(
                created.envelope.userId,
                "wrong-recovery-passphrase-2026",
                created.envelope
            )
        }
        created.plaintextSyncKey.fill(0)
    }

    @Test
    fun envelopeCannotBeReplayedForAnotherAccount() {
        val created = UserSyncKeyCrypto.createEnvelope(
            "00000000-0000-4000-8000-000000000001",
            "a-long-user-chosen-recovery-passphrase"
        )
        assertThrows(IllegalArgumentException::class.java) {
            UserSyncKeyCrypto.unwrapEnvelope(
                "00000000-0000-4000-8000-000000000002",
                "a-long-user-chosen-recovery-passphrase",
                created.envelope
            )
        }
        created.plaintextSyncKey.fill(0)
    }

    @Test
    fun encryptedPayloadIsAuthenticatedAndBoundToItsRecord() {
        val key = ByteArray(32) { it.toByte() }
        val userId = "00000000-0000-4000-8000-000000000001"
        val entityId = "20000000-0000-4000-8000-000000000001"
        val plaintext = """{"request":"private task","state":"NEEDS_REVIEW"}"""
        val encrypted = UserSyncKeyCrypto.encryptPayload(key, userId, "task", entityId, plaintext)

        assertEquals(
            plaintext,
            UserSyncKeyCrypto.decryptPayload(key, userId, "task", entityId, encrypted.ciphertext)
        )
        assertEquals(64, encrypted.payloadSha256.length)

        assertThrows(IllegalArgumentException::class.java) {
            UserSyncKeyCrypto.decryptPayload(key, userId, "note", entityId, encrypted.ciphertext)
        }
        assertThrows(IllegalArgumentException::class.java) {
            UserSyncKeyCrypto.decryptPayload(key, "00000000-0000-4000-8000-000000000002", "task", entityId, encrypted.ciphertext)
        }

        val tampered = java.util.Base64.getDecoder().decode(encrypted.ciphertext)
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 1).toByte()
        assertThrows(IllegalArgumentException::class.java) {
            UserSyncKeyCrypto.decryptPayload(
                key, userId, "task", entityId,
                java.util.Base64.getEncoder().encodeToString(tampered)
            )
        }
        key.fill(0)
    }

    @Test
    fun rejectsWeakRecoveryPassphrases() {
        assertThrows(IllegalArgumentException::class.java) {
            UserSyncKeyCrypto.createEnvelope(
                "00000000-0000-4000-8000-000000000001",
                "too-short"
            )
        }
    }
}
