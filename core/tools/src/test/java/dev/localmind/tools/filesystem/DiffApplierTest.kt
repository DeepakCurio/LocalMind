package dev.localmind.tools.filesystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffApplierTest {

    private val original = """
        fun loop(prompt: String) {
          var ctx = assemble(prompt)
          repeat(8) {
            val out = engine.chat(ctx)
            val call = out.toolCall ?: return out
          }
        }
    """.trimIndent()

    @Test
    fun `a clean hunk applies and keeps its context lines`() {
        val diff = """
            @@ -1,7 +1,9 @@
             fun loop(prompt: String) {
               var ctx = assemble(prompt)
               repeat(8) {
                 val out = engine.chat(ctx)
                 val call = out.toolCall ?: return out
            +    val res = gate.check(call)
            +    ctx += res.observe()
               }
             }
        """.trimIndent()

        val result = DiffApplier.apply(original, diff)
        assertTrue(result is DiffApplier.Result.Applied)
        result as DiffApplier.Result.Applied
        assertEquals(2, result.added)
        assertEquals(0, result.removed)
        assertTrue(result.text.contains("val res = gate.check(call)"))
        // The context must survive: this is the bug the first version had.
        assertTrue(result.text.contains("fun loop(prompt: String) {"))
        assertTrue(result.text.contains("val call = out.toolCall ?: return out"))
        assertEquals(original.lines().size + 2, result.text.lines().size)
    }

    @Test
    fun `a removal is applied`() {
        val diff = """
            @@ -1,3 +1,2 @@
             fun loop(prompt: String) {
            -  var ctx = assemble(prompt)
               repeat(8) {
        """.trimIndent()

        val result = DiffApplier.apply(original, diff) as DiffApplier.Result.Applied
        assertTrue(!result.text.contains("var ctx = assemble(prompt)"))
        assertEquals(1, result.removed)
    }

    @Test
    fun `context that does not exist is refused, not guessed`() {
        val diff = """
            @@ -1,3 +1,4 @@
             fun somethingElse() {
            +  println("x")
             }
        """.trimIndent()

        assertTrue(DiffApplier.apply(original, diff) is DiffApplier.Result.Failed)
    }

    @Test
    fun `whitespace differences in context still match`() {
        val diff = """
            @@ -1,2 +1,3 @@
            fun loop(prompt: String) {
            +  // note
              var ctx = assemble(prompt)
        """.trimIndent()

        assertTrue(DiffApplier.apply(original, diff) is DiffApplier.Result.Applied)
    }

    @Test
    fun `an empty diff is refused`() {
        assertTrue(DiffApplier.apply(original, "no hunks here") is DiffApplier.Result.Failed)
    }
}
