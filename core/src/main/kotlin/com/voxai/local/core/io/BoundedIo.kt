package com.voxai.local.core.io

import java.io.InputStream
import java.io.OutputStream
import java.io.Reader

/**
 * Caps how much text or how many bytes a caller will accept.
 *
 * Used for Hugging Face JSON bodies and for zip extraction so a lying size
 * cannot fill memory or disk.
 */
object BoundedIo {
    /**
     * Read at most [maxChars] from [reader]. Extra characters are discarded
     * without buffering the rest of the stream.
     */
    fun readChars(reader: Reader, maxChars: Int): String {
        require(maxChars >= 0)
        if (maxChars == 0) return ""
        val out = StringBuilder(minOf(maxChars, 8_192))
        val buffer = CharArray(4_096)
        while (out.length < maxChars) {
            val want = minOf(buffer.size, maxChars - out.length)
            val count = reader.read(buffer, 0, want)
            if (count < 0) break
            if (count == 0) continue
            out.append(buffer, 0, count)
        }
        return out.toString()
    }

    /**
     * Copy [input] to [output], writing at most [maxBytes] more bytes.
     * Returns the number of bytes written. Throws [BoundedIoException] when
     * the stream still has data after the cap.
     */
    fun copyCapped(input: InputStream, output: OutputStream, maxBytes: Long): Long {
        require(maxBytes >= 0)
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return written
            if (count == 0) continue
            if (written + count > maxBytes) {
                throw BoundedIoException("too-large")
            }
            output.write(buffer, 0, count)
            written += count
        }
    }
}

/** Stream exceeded the configured cap. */
class BoundedIoException(message: String) : Exception(message)
