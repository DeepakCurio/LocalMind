package dev.localmind.data

import dev.localmind.data.files.GitIgnore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WS-003: the project's own `.gitignore`.
 *
 * The cases are the ones the format defines, not a subset invented here.
 */
class GitIgnoreTest {

    @Test
    fun `a plain name matches at any depth`() {
        val ignore = GitIgnore.parse("build")
        assertTrue(ignore.matches("build"))
        assertTrue(ignore.matches("app/build"))
        assertTrue(ignore.matches("x/y/build"))
        assertFalse(ignore.matches("build.gradle.kts"))
    }

    @Test
    fun `a trailing slash matches directories and what is inside them`() {
        val ignore = GitIgnore.parse("build/")
        assertTrue(ignore.matches("build", isDirectory = true))
        assertTrue(ignore.matches("app/build/output.txt"))
        // A file called "build" is not a directory and is not matched by the rule
        // itself, but git still ignores the directory that contains it.
        assertFalse(ignore.matches("build", isDirectory = false))
    }

    @Test
    fun `a leading slash anchors to the root`() {
        val ignore = GitIgnore.parse("/secret.txt")
        assertTrue(ignore.matches("secret.txt"))
        assertFalse(ignore.matches("app/secret.txt"))
    }

    @Test
    fun `a slash in the middle anchors too`() {
        val ignore = GitIgnore.parse("docs/generated")
        assertTrue(ignore.matches("docs/generated"))
        assertFalse(ignore.matches("app/docs/generated"))
    }

    @Test
    fun `star does not cross a slash`() {
        val ignore = GitIgnore.parse("*.log")
        assertTrue(ignore.matches("build.log"))
        assertTrue(ignore.matches("logs/build.log"))
        assertFalse(ignore.matches("logs/build.txt"))
    }

    @Test
    fun `double star crosses directories`() {
        val ignore = GitIgnore.parse("**/generated/*.kt")
        assertTrue(ignore.matches("generated/A.kt"))
        assertTrue(ignore.matches("app/src/generated/B.kt"))
        assertFalse(ignore.matches("app/src/generated/B.java"))
    }

    @Test
    fun `negation re-includes a path, last rule wins`() {
        val ignore = GitIgnore.parse(
            """
            *.log
            !keep.log
            """.trimIndent(),
        )
        assertTrue(ignore.matches("debug.log"))
        assertFalse(ignore.matches("keep.log"))
    }

    @Test
    fun `comments and blank lines are ignored`() {
        val ignore = GitIgnore.parse(
            """
            # a comment

            build
            """.trimIndent(),
        )
        assertTrue(ignore.matches("build"))
        assertFalse(ignore.matches("# a comment"))
    }

    @Test
    fun `question mark matches one character`() {
        val ignore = GitIgnore.parse("file?.txt")
        assertTrue(ignore.matches("file1.txt"))
        assertFalse(ignore.matches("file12.txt"))
    }

    @Test
    fun `an empty file ignores nothing`() {
        assertTrue(GitIgnore.parse("").isEmpty)
        assertFalse(GitIgnore.parse("").matches("anything"))
    }

    @Test
    fun `dotfiles in the pattern are literal`() {
        val ignore = GitIgnore.parse(".env.local")
        assertTrue(ignore.matches(".env.local"))
        // the dot must not behave as a regex wildcard
        assertFalse(ignore.matches("xenv.local"))
    }
}
