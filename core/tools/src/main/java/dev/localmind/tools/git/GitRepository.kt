package dev.localmind.tools.git

import dev.localmind.data.files.FileStore
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.Inflater

/**
 * A small, read-only Git reader.
 *
 * There is no git binary on an Android phone, and shelling out to Termux is not
 * a dependency we can require. So this reads the repository the way git stores
 * it: refs, then loose objects (zlib) for commits, trees and blobs.
 *
 * What it cannot do: read packed objects (a `git gc`'d repository) or the index
 * file. When it hits a packfile it says so in [Status.degraded] instead of
 * pretending the repository is empty — an agent that silently reports "no
 * changes" is worse than one that says "I cannot see this".
 */
class GitRepository(private val files: FileStore) {

    data class Head(val branch: String?, val sha: String, val detached: Boolean)

    data class Commit(val sha: String, val tree: String, val parent: String?, val message: String, val author: String)

    data class Status(
        val available: Boolean,
        val head: Head?,
        val added: List<String> = emptyList(),
        val modified: List<String> = emptyList(),
        val deleted: List<String> = emptyList(),
        val degraded: String? = null,
    ) {
        val clean: Boolean get() = available && added.isEmpty() && modified.isEmpty() && deleted.isEmpty()
        val changeCount: Int get() = added.size + modified.size + deleted.size
    }

    sealed interface ReadResult<out T> {
        data class Ok<T>(val value: T) : ReadResult<T>
        data class Missing(val reason: String) : ReadResult<Nothing>
    }

    suspend fun head(): ReadResult<Head> {
        val headText = readText(".git/HEAD")
            ?: return ReadResult.Missing("No .git folder in the workspace, so this is not a repository")
        val trimmed = headText.trim()
        if (trimmed.startsWith("ref:")) {
            val ref = trimmed.removePrefix("ref:").trim()
            val sha = readText(".git/$ref")?.trim()
                ?: packedRef(ref)
                ?: return ReadResult.Missing("Ref $ref has no commit yet (no commits on this branch)")
            return ReadResult.Ok(Head(branch = ref.substringAfterLast('/'), sha = sha, detached = false))
        }
        return ReadResult.Ok(Head(branch = null, sha = trimmed, detached = true))
    }

    private suspend fun packedRef(ref: String): String? {
        val packed = readText(".git/packed-refs") ?: return null
        return packed.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.endsWith(" $ref") }
            ?.substringBefore(' ')
    }

    suspend fun commit(sha: String): Commit? {
        val raw = objectBytes(sha) ?: return null
        val header = String(raw, Charsets.UTF_8)
        val tree = header.lineSequence().firstOrNull { it.startsWith("tree ") }?.removePrefix("tree ")?.trim()
            ?: return null
        val parent = header.lineSequence().firstOrNull { it.startsWith("parent ") }
            ?.removePrefix("parent ")?.trim()
        val author = header.lineSequence().firstOrNull { it.startsWith("author ") }
            ?.removePrefix("author ")?.trim().orEmpty()
        val message = header.substringAfter("\n\n", "").trim()
        return Commit(sha, tree, parent, message, author)
    }

    suspend fun log(limit: Int = 10): ReadResult<List<Commit>> {
        val head = when (val result = head()) {
            is ReadResult.Ok -> result.value
            is ReadResult.Missing -> return ReadResult.Missing(result.reason)
        }
        val commits = mutableListOf<Commit>()
        var cursor: String? = head.sha
        var missingObject: String? = null

        while (cursor != null && commits.size < limit) {
            val commit = commit(cursor)
            if (commit == null) {
                missingObject = cursor
                break
            }
            commits += commit
            cursor = commit.parent
        }

        if (commits.isEmpty()) {
            return ReadResult.Missing(
                missingObject?.let { "Commit $it is in a packfile; only loose objects are readable" }
                    ?: "No commits found",
            )
        }
        return ReadResult.Ok(commits)
    }

    /** path -> blob sha for the HEAD commit tree. Empty when packed. */
    suspend fun headTree(): ReadResult<Map<String, String>> {
        val head = when (val result = head()) {
            is ReadResult.Ok -> result.value
            is ReadResult.Missing -> return ReadResult.Missing(result.reason)
        }
        val commit = commit(head.sha)
            ?: return ReadResult.Missing("HEAD commit ${head.sha.take(8)} is not a loose object (packed repository)")

        val out = mutableMapOf<String, String>()
        walkTree(commit.tree, "", out, 0)
        if (out.isEmpty()) {
            return ReadResult.Missing("Could not read the HEAD tree; objects are probably packed")
        }
        return ReadResult.Ok(out)
    }

    private suspend fun walkTree(sha: String, prefix: String, out: MutableMap<String, String>, depth: Int) {
        if (depth > 12 || out.size > 4000) return
        val raw = objectBytes(sha) ?: return
        var index = 0
        while (index < raw.size) {
            val space = indexOf(raw, ' '.code.toByte(), index) ?: break
            val mode = String(raw, index, space - index, Charsets.UTF_8)
            val nul = indexOf(raw, 0.toByte(), space + 1) ?: break
            val name = String(raw, space + 1, nul - space - 1, Charsets.UTF_8)
            if (nul + 21 > raw.size) break
            val objectSha = raw.copyOfRange(nul + 1, nul + 21).joinToString("") { "%02x".format(it) }
            index = nul + 21

            val path = if (prefix.isEmpty()) name else "$prefix/$name"
            when (mode) {
                "40000", "040000" -> walkTree(objectSha, path, out, depth + 1)
                else -> out[path] = objectSha
            }
        }
    }

    suspend fun blob(sha: String): ByteArray? = objectBytes(sha)

    /** Working tree vs HEAD. Bounded, and honest about what it could not read. */
    suspend fun status(maxFiles: Int = 600): Status {
        val headResult = head()
        if (headResult is ReadResult.Missing) {
            return Status(available = false, head = null, degraded = headResult.reason)
        }
        val head = (headResult as ReadResult.Ok).value
        val treeResult = headTree()
        if (treeResult is ReadResult.Missing) {
            return Status(available = true, head = head, degraded = treeResult.reason)
        }
        val tree = (treeResult as ReadResult.Ok).value

        val working = mutableListOf<String>()
        collectWorkingFiles("", 0, working, maxFiles)

        val added = mutableListOf<String>()
        val modified = mutableListOf<String>()
        val deleted = mutableListOf<String>()

        for (path in working) {
            val headSha = tree[path]
            if (headSha == null) {
                added += path
                continue
            }
            val content = runCatching { files.read(path, 2_000_000).bytes }.getOrNull() ?: continue
            if (blobSha(content) != headSha) modified += path
        }
        for (path in tree.keys) {
            if (path !in working) deleted += path
        }

        return Status(
            available = true,
            head = head,
            added = added.sorted(),
            modified = modified.sorted(),
            deleted = deleted.sorted(),
        )
    }

    private suspend fun collectWorkingFiles(
        path: String,
        depth: Int,
        out: MutableList<String>,
        maxFiles: Int,
    ) {
        if (depth > 10 || out.size >= maxFiles) return
        val entries = runCatching { files.list(path) }.getOrDefault(emptyList())
        for (entry in entries) {
            if (out.size >= maxFiles) return
            if (entry.name == ".git") continue
            if (entry.isDirectory) {
                collectWorkingFiles(entry.path, depth + 1, out, maxFiles)
            } else {
                out += entry.path
            }
        }
    }

    // --- object plumbing ----------------------------------------------------

    private suspend fun objectBytes(sha: String): ByteArray? {
        if (sha.length < 4) return null
        val path = ".git/objects/${sha.substring(0, 2)}/${sha.substring(2)}"
        val packed = runCatching { files.read(path, 8_000_000).bytes }.getOrNull() ?: return null
        val inflated = inflate(packed) ?: return null
        val nul = indexOf(inflated, 0.toByte(), 0) ?: return null
        return inflated.copyOfRange(nul + 1, inflated.size)
    }

    private fun inflate(data: ByteArray): ByteArray? = runCatching {
        val inflater = Inflater()
        inflater.setInput(data)
        val out = ByteArrayOutputStream(data.size * 4)
        val buffer = ByteArray(8192)
        while (!inflater.finished()) {
            val read = inflater.inflate(buffer)
            if (read == 0 && inflater.needsInput()) break
            out.write(buffer, 0, read)
        }
        inflater.end()
        out.toByteArray()
    }.getOrNull()

    private suspend fun readText(path: String): String? =
        runCatching { String(files.read(path, 400_000).bytes, Charsets.UTF_8) }.getOrNull()

    private fun indexOf(data: ByteArray, target: Byte, from: Int): Int? {
        for (i in from until data.size) if (data[i] == target) return i
        return null
    }

    companion object {
        /** git's blob id: sha1("blob <len>\0" + content). */
        fun blobSha(content: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-1")
            digest.update("blob ${content.size}".toByteArray())
            digest.update(0)
            digest.update(content)
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
