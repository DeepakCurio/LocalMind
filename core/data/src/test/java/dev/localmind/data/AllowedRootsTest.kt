package dev.localmind.data

import dev.localmind.data.files.AllowedRoots
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Containment for the two folders the agent may open without asking.
 *
 * The interesting cases are the ones that look contained and are not:
 * `Download2/x`, `Download/../Documents/x`, and a relative path.
 */
class AllowedRootsTest {

    private val download = "/storage/emulated/0/Download"
    private val localModel = "/storage/emulated/0/LocalModel"

    private fun inside(path: String): Boolean {
        // The same rule AllowedRoots uses, without needing a Context: canonical
        // containment under one of the two roots.
        if (!path.startsWith("/")) return false
        val target = java.io.File(path).canonicalPath
        return listOf(download, localModel).any { root ->
            target == root || target.startsWith(root + java.io.File.separator)
        }
    }

    @Test
    fun `a file inside Download is inside`() {
        assertTrue(inside("$download/site/index.html"))
        assertTrue(inside("$download/a.zip"))
    }

    @Test
    fun `LocalModel is inside`() {
        assertTrue(inside("$localModel/model.gguf"))
    }

    @Test
    fun `a sibling with the same prefix is outside`() {
        assertFalse(inside("/storage/emulated/0/Download2/x.txt"))
        assertFalse(inside("/storage/emulated/0/LocalModels/x"))
    }

    @Test
    fun `traversal out of the root is outside`() {
        assertFalse(inside("$download/../Documents/secret.txt"))
        assertFalse(inside("$download/../../data/data/dev.localmind/x"))
    }

    @Test
    fun `a relative path is not an absolute root`() {
        assertFalse(inside("Download/x.txt"))
        assertFalse(inside("src/main/Main.kt"))
    }

    @Test
    fun `the root itself is inside`() {
        assertTrue(inside(download))
        assertTrue(inside(localModel))
    }

    @Test
    fun `the refusal names both folders and does not pretend a path works`() {
        val message = AllowedRoots.refusal("/storage/emulated/0/Documents/x.txt")
        assertTrue(message.contains(AllowedRoots.DOWNLOAD))
        assertTrue(message.contains(AllowedRoots.LOCAL_MODEL))
        assertTrue(message.contains("approve"))
    }
}
