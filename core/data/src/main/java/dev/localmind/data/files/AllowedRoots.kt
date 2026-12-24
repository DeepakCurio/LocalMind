package dev.localmind.data.files

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * The two folders the agent may use without asking, by absolute path.
 *
 * The project folder arrives through the Storage Access Framework, which grants
 * exactly one tree and is the right default for a repository. It does not cover
 * the two places a user actually drops things on a phone, and on some devices
 * `Download` does not even list through SAF. With all-files access granted, these
 * two roots are opened directly, and everything else still needs approval:
 *
 *   * `/storage/emulated/0/Download` — where a browser or a chat app saves a file
 *   * `/storage/emulated/0/LocalModel` — this app's own shared folder, created on
 *     first use
 *
 * Containment is checked on the **canonical** path of the file and of the root,
 * so `Download/../Documents/x` is outside, and a path that merely starts with the
 * root's name (`Download2/x`) is outside too.
 */
object AllowedRoots {

    const val DOWNLOAD = "Download"
    const val LOCAL_MODEL = "LocalModel"

    /** The roots, in the order they are offered to the model. */
    fun paths(context: Context): List<File> {
        val shared = Environment.getExternalStorageDirectory() ?: return emptyList()
        val localModel = File(shared, LOCAL_MODEL).apply { if (!exists()) runCatching { mkdirs() } }
        return listOf(File(shared, DOWNLOAD), localModel).filter { it.isDirectory }
    }

    /** The roots as absolute paths, for the prompt and for error messages. */
    fun displayPaths(context: Context): List<String> = paths(context).map { it.absolutePath }

    /**
     * Resolves an absolute path to a file inside an allowed root, or null.
     *
     * Null means "not one of ours": the caller must fall back to the SAF tree or
     * to an approval, never to a silent read.
     */
    fun resolveInside(context: Context, path: String): File? {
        if (!path.startsWith("/")) return null
        val roots = paths(context)
        if (roots.isEmpty()) return null
        val target = runCatching { File(path).canonicalFile }.getOrNull() ?: return null
        for (root in roots) {
            val rootPath = runCatching { root.canonicalFile }.getOrNull() ?: continue
            // Canonical containment, not a string prefix: Download2/ and
            // Download/../x are both outside.
            if (target.path == rootPath.path) return target
            if (target.path.startsWith(rootPath.path + File.separator)) return target
        }
        return null
    }

    /** True when this absolute path may be read and written without asking. */
    fun isAllowed(context: Context, path: String): Boolean = resolveInside(context, path) != null

    /** The message a tool shows for an absolute path outside the roots. */
    fun refusal(path: String): String =
        "$path is outside the folders this app may open on its own " +
            "(${DOWNLOAD} and $LOCAL_MODEL). Ask the user to approve it, or pick a project folder."
}
