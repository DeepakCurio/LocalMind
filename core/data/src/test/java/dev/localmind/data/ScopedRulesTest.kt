package dev.localmind.data

import dev.localmind.data.files.ScopedRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Blueprint §3: rules that apply only to certain paths, enforced in code. */
class ScopedRulesTest {

    private val rules = ScopedRules.parse(
        """
        # glob            effect
        src/api/**        approval
        **/*.sql          approval
        docs/**           read-only
        **/*.min.js       deny
        """.trimIndent(),
    )

    @Test
    fun `a path outside every rule is allowed`() {
        assertEquals(ScopedRules.Effect.ALLOW, rules.effectFor("src/main/Main.kt"))
        assertTrue(rules.canWriteWithoutApproval("src/main/Main.kt"))
    }

    @Test
    fun `an approval scope cannot be written without asking`() {
        assertEquals(ScopedRules.Effect.APPROVAL, rules.effectFor("src/api/Users.kt"))
        assertFalse(rules.canWriteWithoutApproval("src/api/Users.kt"))
        // but it can still be read, so the model can look before proposing
        assertTrue(rules.canRead("src/api/Users.kt"))
    }

    @Test
    fun `a read-only scope blocks writes but not reads`() {
        assertEquals(ScopedRules.Effect.READ_ONLY, rules.effectFor("docs/README.md"))
        assertTrue(rules.canRead("docs/README.md"))
        assertFalse(rules.canWriteWithoutApproval("docs/README.md"))
    }

    @Test
    fun `a deny scope blocks reads as well`() {
        assertEquals(ScopedRules.Effect.DENY, rules.effectFor("web/app.min.js"))
        assertFalse(rules.canRead("web/app.min.js"))
        assertFalse(rules.canWriteWithoutApproval("web/app.min.js"))
    }

    @Test
    fun `double star matches at any depth`() {
        assertEquals(ScopedRules.Effect.APPROVAL, rules.effectFor("db/migrations/001.sql"))
        assertEquals(ScopedRules.Effect.APPROVAL, rules.effectFor("001.sql"))
    }

    @Test
    fun `the last matching rule wins`() {
        val narrowed = ScopedRules.parse(
            """
            docs/**      read-only
            docs/draft/**  deny
            """.trimIndent(),
        )
        assertEquals(ScopedRules.Effect.READ_ONLY, rules.effectFor("docs/README.md"))
        assertEquals(ScopedRules.Effect.DENY, narrowed.effectFor("docs/draft/a.md"))
    }

    @Test
    fun `an unknown effect is ignored rather than guessed`() {
        val typo = ScopedRules.parse("src/** alow")
        assertTrue(typo.isEmpty)
        assertEquals(ScopedRules.Effect.ALLOW, typo.effectFor("src/Anything.kt"))
    }

    @Test
    fun `comments and blank lines are skipped`() {
        val onlyComments = ScopedRules.parse("# nothing here\n\n")
        assertTrue(onlyComments.isEmpty)
    }

    @Test
    fun `the refusal names the rule file and the effect`() {
        assertTrue(ScopedRules.refusal("docs/a.md", ScopedRules.Effect.READ_ONLY).contains("read-only"))
        assertTrue(ScopedRules.refusal("x", ScopedRules.Effect.DENY).contains(ScopedRules.FILE_NAME))
    }
}
