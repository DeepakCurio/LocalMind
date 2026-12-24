package dev.localmind.data.files

import java.io.InputStream

/**
 * Bounded reads that work on every supported Android version.
 *
 * `InputStream.readNBytes(int)` is API 33. This app's minSdk is 26, so every
 * call to it is a `NoSuchMethodError` on Android 8 to 12 — in the web fetcher and
 * in the absolute-path file read. A unit test on the JVM cannot see it, because
 * the JVM has the method.
 */
object StreamReads {

    /** Reads up to [max] bytes, stopping early at end of stream. */
    fun readUpTo(input: InputStream, max: Int): ByteArray {
        if (max <= 0) return ByteArray(0)
        val out = java.io.ByteArrayOutputStream(minOf(max, 8192))
        val buffer = ByteArray(8192)
        var remaining = max
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }
}
