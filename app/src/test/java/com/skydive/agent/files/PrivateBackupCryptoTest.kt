package com.skydive.agent.files

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateBackupCryptoTest {
    private val password = "Correct Horse Battery Staple"

    @Test
    fun encryptedBackupRoundTripsAndDoesNotContainPlaintext() {
        val input = ("private file backup payload".repeat(90_000)).toByteArray()
        val encrypted = ByteArrayOutputStream()

        val written = PrivateBackupCrypto.encrypt(
            ByteArrayInputStream(input),
            encrypted,
            password,
            4L * 1024L * 1024L
        )

        assertTrue(written > 0L)
        assertFalse(String(encrypted.toByteArray(), Charsets.UTF_8).contains("private file backup payload"))

        val restored = ByteArrayOutputStream()
        PrivateBackupCrypto.decrypt(
            ByteArrayInputStream(encrypted.toByteArray()),
            restored,
            password,
            4L * 1024L * 1024L
        )

        assertArrayEquals(input, restored.toByteArray())
    }

    @Test
    fun wrongPasswordFailsAuthentication() {
        val encrypted = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream("secret".toByteArray()),
            encrypted,
            password,
            128
        )

        assertThrows(IOException::class.java) {
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(encrypted.toByteArray()),
                ByteArrayOutputStream(),
                "Incorrect Passphrase 123",
                128
            )
        }
    }

    @Test
    fun modifiedCiphertextFailsAuthentication() {
        val encrypted = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream("backup data".toByteArray()),
            encrypted,
            password,
            128
        )
        val tampered = encrypted.toByteArray()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0x01).toByte()

        assertThrows(IOException::class.java) {
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(tampered),
                ByteArrayOutputStream(),
                password,
                128
            )
        }
    }

    @Test
    fun encryptedAndDecryptedStreamsEnforceByteLimits() {
        val encrypted = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            PrivateBackupCrypto.encrypt(
                ByteArrayInputStream(ByteArray(129)),
                encrypted,
                password,
                128
            )
        }

        val valid = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream(ByteArray(129)),
            valid,
            password,
            256
        )
        assertThrows(IOException::class.java) {
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(valid.toByteArray()),
                ByteArrayOutputStream(),
                password,
                128
            )
        }
    }

    @Test
    fun eachBackupUsesFreshSaltAndNonce() {
        val plain = "same file backup".toByteArray()
        val first = ByteArrayOutputStream()
        val second = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(ByteArrayInputStream(plain), first, password, 128)
        PrivateBackupCrypto.encrypt(ByteArrayInputStream(plain), second, password, 128)
        assertFalse(first.toByteArray().contentEquals(second.toByteArray()))
    }

    @Test
    fun truncatedAuthenticationTagIsRejected() {
        val encrypted = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream("restore me safely".toByteArray()),
            encrypted,
            password,
            128
        )
        val truncated = encrypted.toByteArray().copyOf(encrypted.size() - 5)
        assertThrows(IOException::class.java) {
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(truncated),
                ByteArrayOutputStream(),
                password,
                128
            )
        }
    }

    @Test
    fun passphraseUpperBoundIsEnforced() {
        PrivateBackupCrypto.validatePassphrase("A".repeat(128))
        assertThrows(IllegalArgumentException::class.java) {
            PrivateBackupCrypto.validatePassphrase("A".repeat(129))
        }
    }

    @Test
    fun missingFooterIsRejectedEvenWhenAllDataChunksAreValid() {
        val encrypted = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream("short archive".toByteArray()),
            encrypted,
            password,
            128
        )
        val truncated = encrypted.toByteArray().copyOf(encrypted.size() - 8)
        assertThrows(IOException::class.java) {
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(truncated),
                ByteArrayOutputStream(),
                password,
                128
            )
        }
    }

    @Test
    fun authenticatedFooterRejectsTrailingData() {
        val encrypted = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream("small data".toByteArray()),
            encrypted,
            password,
            128
        )
        val appended = encrypted.toByteArray() + byteArrayOf(1, 2, 3)
        assertThrows(IllegalArgumentException::class.java) {
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(appended),
                ByteArrayOutputStream(),
                password,
                128
            )
        }
    }

    @Test
    fun reorderedEncryptedChunksFailAuthentication() {
        val plain = ByteArray(PrivateBackupCrypto.CHUNK_BYTES * 2) { index ->
            (index % 251).toByte()
        }
        val encrypted = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream(plain),
            encrypted,
            password,
            plain.size.toLong()
        )
        val bytes = encrypted.toByteArray()
        val headerLength = "SPACEDRIVE-BACKUP-V1".toByteArray(Charsets.US_ASCII).size + 16
        val firstFrameLength = 4 + 12 + PrivateBackupCrypto.CHUNK_BYTES + 16
        val secondFrameStart = headerLength + firstFrameLength
        val secondFrameLength = 4 + 12 + PrivateBackupCrypto.CHUNK_BYTES + 16
        val prefix = bytes.copyOfRange(0, headerLength)
        val second = bytes.copyOfRange(secondFrameStart, secondFrameStart + secondFrameLength)
        val first = bytes.copyOfRange(headerLength, secondFrameStart)
        val footer = bytes.copyOfRange(secondFrameStart + secondFrameLength, bytes.size)
        val reordered = prefix + second + first + footer

        assertThrows(IOException::class.java) {
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(reordered),
                ByteArrayOutputStream(),
                password,
                plain.size.toLong()
            )
        }
    }

    @Test
    fun exactMaximumArchiveSizeIsAcceptedButAnExtraByteIsRejected() {
        val exact = ByteArray(PrivateBackupCrypto.CHUNK_BYTES + 17) { it.toByte() }
        val encrypted = ByteArrayOutputStream()
        PrivateBackupCrypto.encrypt(
            ByteArrayInputStream(exact),
            encrypted,
            password,
            exact.size.toLong()
        )
        val restored = ByteArrayOutputStream()
        PrivateBackupCrypto.decrypt(
            ByteArrayInputStream(encrypted.toByteArray()),
            restored,
            password,
            exact.size.toLong()
        )
        assertArrayEquals(exact, restored.toByteArray())

        assertThrows(IOException::class.java) {
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(encrypted.toByteArray()),
                ByteArrayOutputStream(),
                password,
                exact.size.toLong() - 1L
            )
        }
    }

    @Test
    fun invalidPassphraseAndUnsupportedHeaderAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            PrivateBackupCrypto.validatePassphrase("short")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrivateBackupCrypto.decrypt(
                ByteArrayInputStream(ByteArray(64)),
                ByteArrayOutputStream(),
                password,
                128
            )
        }
    }
}
