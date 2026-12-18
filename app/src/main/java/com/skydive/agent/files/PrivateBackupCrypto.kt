package com.skydive.agent.files

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase-encrypted, chunk-authenticated backup stream.
 *
 * Every 1 MiB frame has an independent AES-256-GCM nonce/tag and binds the archive header,
 * frame index and plaintext size as AAD. An authenticated footer binds the final frame count
 * and plaintext length, so truncation, reordering and appended records are rejected.
 */
object PrivateBackupCrypto {
    const val KDF_ITERATIONS = 600_000
    const val CHUNK_BYTES = 1024 * 1024
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val KEY_BYTES = 32
    private const val TAG_BYTES = 16
    private const val TAG_BITS = 128
    private const val MIN_PASSPHRASE_CHARS = 12
    private const val MAX_PASSPHRASE_CHARS = 128
    private val magic = "SPACEDRIVE-BACKUP-V1".toByteArray(Charsets.US_ASCII)
    private val random = SecureRandom()
    private val chunkLabel = "chunk".toByteArray(Charsets.US_ASCII)
    private val footerLabel = "footer".toByteArray(Charsets.US_ASCII)

    fun encrypt(
        source: InputStream,
        destination: OutputStream,
        passphrase: String,
        maximumPlaintextBytes: Long
    ): Long {
        validatePassphrase(passphrase)
        require(maximumPlaintextBytes > 0L)
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val header = magic + salt
        val key = deriveKey(passphrase, salt)
        val output = DataOutputStream(destination)
        try {
            output.write(header)
            var totalBytes = 0L
            var frameIndex = 0L

            while (totalBytes < maximumPlaintextBytes) {
                val allowance = minOf(CHUNK_BYTES.toLong(), maximumPlaintextBytes - totalBytes).toInt()
                val chunk = ByteArray(allowance)
                val count = readChunk(source, chunk)
                if (count == 0) break

                try {
                    val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
                    val cipher = newCipher(Cipher.ENCRYPT_MODE, key, nonce)
                    cipher.updateAAD(chunkAad(header, frameIndex, count))
                    val encrypted = cipher.doFinal(chunk, 0, count)
                    output.writeInt(count)
                    output.write(nonce)
                    output.write(encrypted)
                    encrypted.fill(0)
                    totalBytes += count.toLong()
                    frameIndex++
                } finally {
                    chunk.fill(0)
                }
            }

            // Reject one byte beyond the declared archive limit before writing a valid footer.
            if (totalBytes == maximumPlaintextBytes && source.read() != -1) {
                throw IOException("The encrypted backup exceeds its configured size limit.")
            }

            val footerNonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
            val footerCipher = newCipher(Cipher.ENCRYPT_MODE, key, footerNonce)
            footerCipher.updateAAD(footerAad(header, frameIndex, totalBytes))
            val footerTag = footerCipher.doFinal(ByteArray(0))
            output.writeInt(0)
            output.write(footerNonce)
            output.write(footerTag)
            output.flush()
            return totalBytes
        } finally {
            key.fill(0)
        }
    }

    fun decrypt(
        source: InputStream,
        destination: OutputStream,
        passphrase: String,
        maximumPlaintextBytes: Long
    ): Long {
        validatePassphrase(passphrase)
        require(maximumPlaintextBytes > 0L)
        val input = DataInputStream(source)
        val header = ByteArray(magic.size + SALT_BYTES)
        readFully(input, header)
        require(header.copyOfRange(0, magic.size).contentEquals(magic)) {
            "This is not a supported SpaceDrive backup."
        }
        val salt = header.copyOfRange(magic.size, header.size)
        val key = deriveKey(passphrase, salt)
        val output = DataOutputStream(destination)
        try {
            var totalBytes = 0L
            var frameIndex = 0L
            var finalDataFrameSeen = false
            val maximumFrames = maximumPlaintextBytes / CHUNK_BYTES +
                if (maximumPlaintextBytes % CHUNK_BYTES == 0L) 0L else 1L

            while (true) {
                val frameSize = try {
                    input.readInt()
                } catch (failure: EOFException) {
                    throw IOException("The backup is truncated or has no authenticated footer.", failure)
                }
                if (frameSize !in 0..CHUNK_BYTES) {
                    throw IOException("The backup contains an invalid encrypted frame size.")
                }
                if (frameSize > 0 && (finalDataFrameSeen || frameIndex >= maximumFrames)) {
                    throw IOException("The backup contains too many or out-of-order encrypted frames.")
                }

                val nonce = ByteArray(NONCE_BYTES)
                readFully(input, nonce)
                if (frameSize == 0) {
                    val footerTag = ByteArray(TAG_BYTES)
                    readFully(input, footerTag)
                    val footerCipher = newCipher(Cipher.DECRYPT_MODE, key, nonce)
                    footerCipher.updateAAD(footerAad(header, frameIndex, totalBytes))
                    try {
                        require(footerCipher.doFinal(footerTag).isEmpty()) {
                            "The backup footer is invalid."
                        }
                    } catch (failure: GeneralSecurityException) {
                        throw IOException(
                            "The backup password is incorrect, or its footer was modified.",
                            failure
                        )
                    }
                    require(input.read() == -1) { "The backup contains data after its authenticated footer." }
                    output.flush()
                    return totalBytes
                }

                if (frameSize.toLong() > maximumPlaintextBytes - totalBytes) {
                    throw IOException("The decrypted backup exceeds its configured size limit.")
                }
                val encrypted = ByteArray(frameSize + TAG_BYTES)
                readFully(input, encrypted)
                val cipher = newCipher(Cipher.DECRYPT_MODE, key, nonce)
                cipher.updateAAD(chunkAad(header, frameIndex, frameSize))
                val plaintext = try {
                    cipher.doFinal(encrypted)
                } catch (failure: GeneralSecurityException) {
                    throw IOException(
                        "The backup password is incorrect, or an encrypted file chunk was modified.",
                        failure
                    )
                }
                require(plaintext.size == frameSize) {
                    plaintext.fill(0)
                    "An encrypted backup chunk has an invalid size."
                }
                output.write(plaintext)
                totalBytes += plaintext.size.toLong()
                frameIndex++
                if (frameSize < CHUNK_BYTES) finalDataFrameSeen = true
                plaintext.fill(0)
                encrypted.fill(0)
            }
        } finally {
            key.fill(0)
        }
    }

    fun validatePassphrase(passphrase: String) {
        require(passphrase.length in MIN_PASSPHRASE_CHARS..MAX_PASSPHRASE_CHARS) {
            "Use a backup password between 12 and 128 characters."
        }
    }

    private fun newCipher(mode: Int, key: ByteArray, nonce: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        }

    private fun chunkAad(header: ByteArray, index: Long, length: Int): ByteArray =
        header + chunkLabel + ByteBuffer.allocate(12).putLong(index).putInt(length).array()

    private fun footerAad(header: ByteArray, count: Long, totalBytes: Long): ByteArray =
        header + footerLabel + ByteBuffer.allocate(16).putLong(count).putLong(totalBytes).array()

    private fun deriveKey(passphrase: String, salt: ByteArray): ByteArray {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, KDF_ITERATIONS, KEY_BYTES * 8)
        chars.fill('\u0000')
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun readChunk(input: InputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val count = input.read(buffer, offset, buffer.size - offset)
            if (count < 0) break
            if (count == 0) {
                val next = input.read()
                if (next < 0) break
                buffer[offset++] = next.toByte()
            } else {
                offset += count
            }
        }
        return offset
    }

    private fun readFully(input: InputStream, output: ByteArray) {
        var offset = 0
        while (offset < output.size) {
            val count = input.read(output, offset, output.size - offset)
            if (count < 0) throw IOException("The backup is truncated.")
            if (count == 0) {
                val next = input.read()
                if (next < 0) throw IOException("The backup is truncated.")
                output[offset++] = next.toByte()
            } else {
                offset += count
            }
        }
    }
}
