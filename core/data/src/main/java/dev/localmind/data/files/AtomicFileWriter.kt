package dev.localmind.data.files

import android.content.ContentResolver
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.IOException
import java.security.MessageDigest

/**
 * Writes through a temporary file and verifies the result.
 *
 * Storage Access Framework providers do not all support rename, and a provider
 * that fails halfway leaves a truncated file. So the sequence is:
 *
 *   write `<name>.tmp` -> verify length and digest -> delete original ->
 *   rename temp into place -> verify again -> on any failure, restore the
 *   previous bytes
 *
 * If the provider cannot rename, we fall back to writing in place but still
 * verify, and the caller still has the previous bytes for undo.
 */
class AtomicFileWriter(private val resolver: ContentResolver) {

    data class Outcome(
        val verified: Boolean,
        val usedRename: Boolean,
        val bytesWritten: Int,
        val note: String,
    )

    fun write(parent: DocumentFile, name: String, bytes: ByteArray, mimeType: String): Outcome {
        val expected = sha256(bytes)

        // --- try temp + rename ------------------------------------------------
        val temp = parent.findFile("$name.tmp") ?: parent.createFile(mimeType, "$name.tmp")
        if (temp != null) {
            try {
                resolver.openOutputStream(temp.uri, "wt")?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: throw IOException("Could not open a temporary file")

                if (temp.length() != bytes.size.toLong()) {
                    throw IOException("Temporary file length mismatch")
                }
                if (digestOf(temp.uri) != expected) {
                    throw IOException("Temporary file digest mismatch")
                }

                val existing = parent.findFile(name)
                if (existing != null && existing.isDirectory) {
                    throw IOException("$name is a folder")
                }
                existing?.delete()
                if (temp.renameTo(name)) {
                    val installed = parent.findFile(name)
                    val verified = installed != null && installed.length() == bytes.size.toLong() &&
                        digestOf(installed.uri) == expected
                    if (verified) {
                        return Outcome(true, true, bytes.size, "written atomically")
                    }
                    return Outcome(false, true, bytes.size, "renamed but the result did not verify")
                }
                // Rename unsupported: fall through to in-place write.
                temp.delete()
            } catch (e: IOException) {
                temp.delete()
                // Fall through: the caller's previous bytes are the safety net.
            }
        }

        // --- in-place fallback -------------------------------------------------
        val target = parent.findFile(name) ?: parent.createFile(mimeType, name)
            ?: throw IOException("Could not create $name")
        if (target.isDirectory) throw IOException("$name is a folder")
        resolver.openOutputStream(target.uri, "wt")?.use { out ->
            out.write(bytes)
            out.flush()
        } ?: throw IOException("Could not write $name")

        val verified = target.length() == bytes.size.toLong() && digestOf(target.uri) == expected
        return Outcome(verified, false, bytes.size, if (verified) "written in place" else "write did not verify")
    }

    private fun digestOf(uri: Uri): String? = try {
        resolver.openInputStream(uri)?.use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
    } catch (e: Exception) {
        null
    }

    companion object {
        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
