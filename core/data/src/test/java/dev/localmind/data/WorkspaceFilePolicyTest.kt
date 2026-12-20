package dev.localmind.data

import dev.localmind.data.files.WorkspaceFilePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SEC-001: the index hid secret files and the file tools did not.
 *
 * These cases are the ones a model would actually try: the file by its exact
 * path, a nested one, and the names that merely look secret.
 */
class WorkspaceFilePolicyTest {

    @Test
    fun `env files at the root and nested are secret`() {
        assertEquals(WorkspaceFilePolicy.Kind.SECRET, WorkspaceFilePolicy.classify(".env"))
        assertEquals(WorkspaceFilePolicy.Kind.SECRET, WorkspaceFilePolicy.classify("app/.env"))
        assertEquals(WorkspaceFilePolicy.Kind.SECRET, WorkspaceFilePolicy.classify("core/.env.production"))
    }

    @Test
    fun `key material is secret`() {
        for (path in listOf(
            "id_rsa",
            "home/id_ed25519",
            "release.jks",
            "keys/release.keystore",
            "certs/server.pem",
            "certs/server.key",
            "google-services.json",
            "credentials.json",
            ".npmrc",
            ".netrc",
        )) {
            assertEquals("$path must be secret", WorkspaceFilePolicy.Kind.SECRET, WorkspaceFilePolicy.classify(path))
        }
    }

    @Test
    fun `a normal file whose name mentions a key is not secret`() {
        // The classification is by exact name and suffix, not by substring.
        for (path in listOf(
            "KeyboardInput.kt",
            "config.kt",
            "docs/keys.md",
            "src/monkey.py",
            "app/src/main/java/KeyStoreHelper.kt",
        )) {
            assertEquals("$path must be allowed", WorkspaceFilePolicy.Kind.ALLOWED, WorkspaceFilePolicy.classify(path))
        }
    }

    @Test
    fun `generated directories are hidden but not secret`() {
        assertEquals(WorkspaceFilePolicy.Kind.IGNORED, WorkspaceFilePolicy.classify("build/output.txt"))
        assertEquals(WorkspaceFilePolicy.Kind.IGNORED, WorkspaceFilePolicy.classify(".git/config"))
        assertEquals(WorkspaceFilePolicy.Kind.IGNORED, WorkspaceFilePolicy.classify("node_modules/react/index.js"))
        assertFalse(WorkspaceFilePolicy.isSecret("build/output.txt"))
        assertTrue(WorkspaceFilePolicy.isHidden("build/output.txt"))
    }

    @Test
    fun `local properties is hidden, source files are not`() {
        assertTrue(WorkspaceFilePolicy.isHidden("local.properties"))
        assertFalse(WorkspaceFilePolicy.isHidden("app/build.gradle.kts"))
        assertFalse(WorkspaceFilePolicy.isHidden("README.md"))
    }

    @Test
    fun `the refusal names the file and does not repeat its contents`() {
        val message = WorkspaceFilePolicy.refusal(".env")
        assertTrue(message.contains(".env"))
        assertTrue(message.contains("not given to the model"))
    }
}
