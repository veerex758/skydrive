package com.skydive.agent.files

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Copies a stream without ever writing more than the caller's byte budget.
 * The caller owns cleanup of any partial destination after an exception.
 */
internal object BoundedFileCopy {
    fun copy(source: InputStream, destination: OutputStream, maximumBytes: Long): Long {
        require(maximumBytes >= 0L) { "The byte limit cannot be negative." }
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L

        while (true) {
            val count = source.read(buffer)
            if (count < 0) break

            if (count == 0) {
                val nextByte = source.read()
                if (nextByte < 0) break
                if (total >= maximumBytes) {
                    throw IOException("The selected file exceeds the allowed $maximumBytes-byte import limit.")
                }
                destination.write(nextByte)
                total += 1L
                continue
            }

            if (count.toLong() > maximumBytes - total) {
                throw IOException("The selected file exceeds the allowed $maximumBytes-byte import limit.")
            }
            destination.write(buffer, 0, count)
            total += count.toLong()
        }

        destination.flush()
        return total
    }
}
