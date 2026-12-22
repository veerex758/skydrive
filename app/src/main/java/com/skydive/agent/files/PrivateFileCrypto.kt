package com.skydive.agent.files

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Chunk-authenticated encryption for files managed by SpaceDrive.
 *
 * The AES-256 key is non-exportable and stored in Android Keystore. Each chunk
 * uses a fresh random GCM nonce; the authenticated footer detects truncation,
 * reordering and appended data. Callers must decrypt to a temporary file and
 * validate the footer before exposing plaintext outside the app.
 */
object PrivateFileCrypto {
    const val CHUNK_BYTES = 256 * 1024
    const val KEY_ALIAS = "spacedrive.managed-files.v1"

    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private const val TAG_BITS = 128
    private const val FOOTER_BYTES = 4 + 8 + 8 + NONCE_BYTES + TAG_BYTES
    private val magic = "SPACEDRIVE-FILE-V1".toByteArray(Charsets.US_ASCII)
    private val keyLock = Any()

    fun isEncrypted(file: File): Boolean {
        if (!file.isFile || file.length() < magic.size + FOOTER_BYTES) return false
        return runCatching {
            FileInputStream(file).use { input ->
                val header = ByteArray(magic.size)
                readFully(input, header)
                header.contentEquals(magic)
            }
        }.getOrDefault(false)
    }

    fun encrypt(
        context: Context,
        source: InputStream,
        destination: OutputStream,
        maximumPlaintextBytes: Long
    ): Long {
        require(maximumPlaintextBytes >= 0L) { "The file-size limit is invalid." }
        val key = getOrCreateKey(context)
        val header = magic
        val output = DataOutputStream(destination)
        output.write(header)

        var totalBytes = 0L
        var frameIndex = 0L
        while (totalBytes < maximumPlaintextBytes) {
            val allowance = minOf(CHUNK_BYTES.toLong(), maximumPlaintextBytes - totalBytes).toInt()
            val chunk = ByteArray(allowance)
            val count = readChunk(source, chunk)
            if (count == 0) {
                chunk.fill(0)
                break
            }
            try {
                val (cipher, nonce) = newEncryptCipher(key)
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

        if (totalBytes == maximumPlaintextBytes && source.read() != -1) {
            throw IOException("The file exceeds SpaceDrive's managed-file size limit.")
        }

        val (footerCipher, footerNonce) = newEncryptCipher(key)
        footerCipher.updateAAD(footerAad(header, frameIndex, totalBytes))
        val footerTag = footerCipher.doFinal(ByteArray(0))
        output.writeInt(0)
        output.writeLong(frameIndex)
        output.writeLong(totalBytes)
        output.write(footerNonce)
        output.write(footerTag)
        output.flush()
        return totalBytes
    }

    /**
     * Decrypts and authenticates the complete file. A caller should write to a
     * private staging file and publish it only after this method returns.
     */
    fun decrypt(
        context: Context,
        source: InputStream,
        destination: OutputStream,
        maximumPlaintextBytes: Long
    ): Long {
        require(maximumPlaintextBytes >= 0L) { "The file-size limit is invalid." }
        val input = DataInputStream(source)
        val header = ByteArray(magic.size)
        readFully(input, header)
        require(header.contentEquals(magic)) { "This managed file is not a supported SpaceDrive encrypted file." }

        val key = getOrCreateKey(context)
        var totalBytes = 0L
        var frameIndex = 0L
        var finalDataFrameSeen = false
        val maximumFrames = maximumPlaintextBytes / CHUNK_BYTES +
            if (maximumPlaintextBytes % CHUNK_BYTES == 0L) 0L else 1L

        while (true) {
            val frameSize = try {
                input.readInt()
            } catch (failure: EOFException) {
                throw IOException("The managed file is truncated or has no authenticated footer.", failure)
            }

            if (frameSize == 0) {
                val declaredFrames = input.readLong()
                val declaredBytes = input.readLong()
                val nonce = ByteArray(NONCE_BYTES)
                val tag = ByteArray(TAG_BYTES)
                readFully(input, nonce)
                readFully(input, tag)
                if (declaredFrames != frameIndex || declaredBytes != totalBytes) {
                    throw IOException("The managed file's authenticated footer does not match its contents.")
                }
                val footerCipher = newCipher(Cipher.DECRYPT_MODE, key, nonce)
                footerCipher.updateAAD(footerAad(header, declaredFrames, declaredBytes))
                try {
                    if (footerCipher.doFinal(tag).isNotEmpty()) {
                        throw IOException("The managed file footer is invalid.")
                    }
                } catch (failure: GeneralSecurityException) {
                    throw IOException("The managed file footer failed authentication.", failure)
                }
                require(input.read() == -1) { "The managed file contains data after its authenticated footer." }
                destination.flush()
                return totalBytes
            }

            if (frameSize !in 1..CHUNK_BYTES || finalDataFrameSeen || frameIndex >= maximumFrames) {
                throw IOException("The managed file contains an invalid or out-of-order frame.")
            }
            if (frameSize.toLong() > maximumPlaintextBytes - totalBytes) {
                throw IOException("The decrypted file exceeds SpaceDrive's managed-file size limit.")
            }

            val nonce = ByteArray(NONCE_BYTES)
            readFully(input, nonce)
            val encrypted = ByteArray(frameSize + TAG_BYTES)
            readFully(input, encrypted)
            val cipher = newCipher(Cipher.DECRYPT_MODE, key, nonce)
            cipher.updateAAD(chunkAad(header, frameIndex, frameSize))
            val plaintext = try {
                cipher.doFinal(encrypted)
            } catch (failure: GeneralSecurityException) {
                throw IOException("A managed file chunk failed authentication.", failure)
            }
            try {
                if (plaintext.size != frameSize) {
                    throw IOException("A managed file chunk has an invalid plaintext size.")
                }
                destination.write(plaintext)
                totalBytes += plaintext.size.toLong()
                frameIndex++
                if (frameSize < CHUNK_BYTES) finalDataFrameSeen = true
            } finally {
                plaintext.fill(0)
                encrypted.fill(0)
            }
        }
    }

    /** Exact encoded size for the given plaintext length in the current file format. */
    fun encryptedFileSize(plaintextBytes: Long): Long {
        require(plaintextBytes >= 0L) { "The file-size value is invalid." }
        val frameCount = if (plaintextBytes == 0L) {
            0L
        } else {
            (plaintextBytes - 1L) / CHUNK_BYTES + 1L
        }
        return magic.size.toLong() + plaintextBytes +
            frameCount * (4L + NONCE_BYTES + TAG_BYTES) + FOOTER_BYTES
    }

    /** Returns the authenticated plaintext size without reading every data chunk. */
    fun plaintextSize(
        context: Context,
        file: File,
        maximumPlaintextBytes: Long
    ): Long {
        require(file.isFile && file.length() >= magic.size + FOOTER_BYTES) {
            "The managed file is truncated."
        }
        RandomAccessFile(file, "r").use { input ->
            val header = ByteArray(magic.size)
            input.readFully(header)
            require(header.contentEquals(magic)) {
                "The managed file is not encrypted with the current SpaceDrive format."
            }
            input.seek(input.length() - FOOTER_BYTES)
            require(input.readInt() == 0) { "The managed file has no authenticated footer." }
            val frameCount = input.readLong()
            val totalBytes = input.readLong()
            val nonce = ByteArray(NONCE_BYTES)
            val tag = ByteArray(TAG_BYTES)
            input.readFully(nonce)
            input.readFully(tag)

            val maximumFrames = maximumPlaintextBytes / CHUNK_BYTES +
                if (maximumPlaintextBytes % CHUNK_BYTES == 0L) 0L else 1L
            require(frameCount in 0..maximumFrames && totalBytes in 0..maximumPlaintextBytes) {
                "The managed file footer contains invalid size metadata."
            }
            val cipher = newCipher(Cipher.DECRYPT_MODE, getOrCreateKey(context), nonce)
            cipher.updateAAD(footerAad(header, frameCount, totalBytes))
            try {
                require(cipher.doFinal(tag).isEmpty()) { "The managed file footer is invalid." }
            } catch (failure: GeneralSecurityException) {
                throw IOException("The managed file footer failed authentication.", failure)
            }
            return totalBytes
        }
    }

    private fun getOrCreateKey(context: Context): SecretKey = synchronized(keyLock) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val hasEncryptedFiles = hasEncryptedManagedFiles(context)
        val existingKey = try {
            store.getKey(KEY_ALIAS, null) as? SecretKey
        } catch (failure: GeneralSecurityException) {
            // An invalidated alias can be reset only after no ciphertext depends
            // on it. Otherwise preserve the alias and all files for recovery.
            if (hasEncryptedFiles) {
                throw GeneralSecurityException(
                    "SpaceDrive's managed-file key is unavailable. Existing encrypted files were left untouched.",
                    failure
                )
            }
            store.deleteEntry(KEY_ALIAS)
            null
        }

        existingKey ?: run {
            // Never silently create a replacement key over existing ciphertext.
            // A fresh key would make every existing managed file permanently unreadable.
            if (hasEncryptedFiles) {
                throw GeneralSecurityException(
                    "SpaceDrive's managed-file key is missing. Existing encrypted files were left untouched."
                )
            }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            generator.generateKey()
        }
    }

    private fun hasEncryptedManagedFiles(context: Context): Boolean {
        val buckets = listOf("media", "operations", "imported")
        return buckets.any { bucket ->
            File(context.filesDir, bucket).listFiles().orEmpty().any { file ->
                !file.name.startsWith(".") && hasMagicPrefix(file)

            }
        }
    }

    private fun hasMagicPrefix(file: File): Boolean = runCatching {
        if (!file.isFile || file.length() < "SPACEDRIVE-FILE-".length.toLong()) return@runCatching false
        val prefixLength = minOf(file.length(), magic.size.toLong()).toInt()
        FileInputStream(file).use { input ->
            val prefix = ByteArray(prefixLength)
            var offset = 0
            while (offset < prefix.size) {
                val count = input.read(prefix, offset, prefix.size - offset)
                if (count < 0) return@use false
                offset += count
            }
            prefix.contentEquals(magic.copyOf(prefixLength))
        }
    }.getOrDefault(false)

    /**
     * Let Android Keystore generate the GCM nonce. This respects the key's
     * randomized-encryption requirement; the returned nonce is stored beside
     * the authenticated frame and supplied only when decrypting.
     */
    private fun newEncryptCipher(key: SecretKey): Pair<Cipher, ByteArray> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val nonce = cipher.iv
            ?: throw GeneralSecurityException("Android Keystore did not return a GCM nonce.")
        require(nonce.size == NONCE_BYTES) { "Android Keystore returned an unexpected GCM nonce size." }
        return cipher to nonce
    }

    private fun newCipher(mode: Int, key: SecretKey, nonce: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG_BITS, nonce))
        }

    private fun chunkAad(header: ByteArray, index: Long, length: Int): ByteArray =
        header + "chunk".toByteArray(Charsets.US_ASCII) +
            ByteBuffer.allocate(12).putLong(index).putInt(length).array()

    private fun footerAad(header: ByteArray, count: Long, totalBytes: Long): ByteArray =
        header + "footer".toByteArray(Charsets.US_ASCII) +
            ByteBuffer.allocate(16).putLong(count).putLong(totalBytes).array()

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
            if (count < 0) throw IOException("The managed file is truncated.")
            if (count == 0) {
                val next = input.read()
                if (next < 0) throw IOException("The managed file is truncated.")
                output[offset++] = next.toByte()
            } else {
                offset += count
            }
        }
    }
}
