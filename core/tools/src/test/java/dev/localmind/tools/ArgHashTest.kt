package dev.localmind.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ArgHashTest {

    @Test
    fun `key order does not change the hash`() {
        val a = ArgHash.of("fs_write", """{"path":"a.txt","content":"x"}""")
        val b = ArgHash.of("fs_write", """{"content":"x","path":"a.txt"}""")
        assertEquals(a, b)
    }

    @Test
    fun `a different path changes the hash`() {
        val a = ArgHash.of("fs_write", """{"path":"a.txt"}""")
        val b = ArgHash.of("fs_write", """{"path":"b.txt"}""")
        assertNotEquals(a, b)
    }

    @Test
    fun `a different tool changes the hash`() {
        val a = ArgHash.of("fs_write", """{"path":"a.txt"}""")
        val b = ArgHash.of("patch_apply", """{"path":"a.txt"}""")
        assertNotEquals(a, b)
    }

    @Test
    fun `tokens are one-shot`() {
        val store = ApprovalTokenStore()
        val token = store.issue(
            ApprovalToken(
                id = "t1", tool = "patch_apply", argsHash = "abc", targetPath = "a.kt",
                baseFileHash = "h1", issuedAt = 0, expiresAt = Long.MAX_VALUE,
            ),
        )
        assertEquals(ApprovalTokenStore.Verdict.Valid, store.consume(token.id, "patch_apply", "abc", "h1"))
        assertEquals(ApprovalTokenStore.Verdict.AlreadyUsed, store.consume(token.id, "patch_apply", "abc", "h1"))
    }

    @Test
    fun `a changed file invalidates the approval`() {
        val store = ApprovalTokenStore()
        val token = store.issue(
            ApprovalToken(
                id = "t2", tool = "patch_apply", argsHash = "abc", targetPath = "a.kt",
                baseFileHash = "old", issuedAt = 0, expiresAt = Long.MAX_VALUE,
            ),
        )
        assertEquals(ApprovalTokenStore.Verdict.FileChanged, store.consume(token.id, "patch_apply", "abc", "new"))
    }

    @Test
    fun `changed arguments invalidate the approval`() {
        val store = ApprovalTokenStore()
        val token = store.issue(
            ApprovalToken(
                id = "t3", tool = "patch_apply", argsHash = "abc", targetPath = "a.kt",
                baseFileHash = null, issuedAt = 0, expiresAt = Long.MAX_VALUE,
            ),
        )
        assertEquals(ApprovalTokenStore.Verdict.ArgsChanged, store.consume(token.id, "patch_apply", "xyz", null))
    }
}
