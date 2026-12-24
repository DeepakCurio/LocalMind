package dev.localmind.data.files

/** Thrown when a tool asks for something outside the folder the user approved. */
class UnsafePathException(message: String) : SecurityException(message)

/**
 * Turns a model-supplied path string into segments inside the workspace root.
 *
 * This is layer 3 of the injection defence: the model can write any string it
 * likes, but `..` and absolute escapes never reach the filesystem.
 */
object PathGuard {

    fun segments(path: String): List<String> {
        if (path.contains('\u0000')) throw UnsafePathException("Path contains a null byte")
        val normalized = path.replace('\\', '/').trim()
        val parts = normalized.split('/')
            .filter { it.isNotEmpty() && it != "." }
            .map { it.trim() }

        if (parts.any { it == ".." }) {
            throw UnsafePathException("Path escapes the approved folder: $path")
        }
        if (parts.size > 32) throw UnsafePathException("Path is nested too deeply: $path")
        if (parts.any { it.length > 255 }) throw UnsafePathException("Path segment is too long")
        return parts
    }

    fun relative(path: String): String = segments(path).joinToString("/")

    fun displayName(path: String): String = segments(path).lastOrNull() ?: "workspace"
}
