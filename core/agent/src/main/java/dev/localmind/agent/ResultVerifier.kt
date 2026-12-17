package dev.localmind.agent

import dev.localmind.tools.execution.ExecutionResult
import dev.localmind.tools.execution.JobState

/**
 * Checks that the thing the agent said happened actually happened.
 *
 * The blueprint's definition of done is explicit about this: "do not show a green
 * success state just because the model produced a plausible answer". So the
 * verifier only reports what it can prove — a file hash it re-read, or an exit
 * code a backend returned.
 */
class ResultVerifier {

    data class Check(val name: String, val passed: Boolean, val detail: String)

    data class Report(val checks: List<Check>) {
        val verified: Boolean get() = checks.any { it.passed }
        val hasFailure: Boolean get() = checks.any { !it.passed }

        fun summary(): String = when {
            checks.isEmpty() -> "Nothing was executed or changed, so nothing is verified."
            verified && !hasFailure -> checks.joinToString("; ") { "${it.name}: ok" }
            else -> checks.joinToString("; ") { "${it.name}: ${if (it.passed) "ok" else "failed"}" }
        }
    }

    fun verifyFileWrite(path: String, expectedHash: String?, actualHash: String?): Check =
        Check(
            name = "write:$path",
            passed = expectedHash != null && actualHash != null && expectedHash == actualHash,
            detail = when {
                expectedHash == null -> "no expected hash was recorded"
                actualHash == null -> "the file could not be re-read"
                expectedHash != actualHash -> "content differs after the write"
                else -> "re-read matches"
            },
        )

    fun verifyExecution(result: ExecutionResult?): Check = when {
        result == null -> Check("execution", false, "no job result")
        result.state == JobState.UNAVAILABLE -> Check("execution", false, "no backend could run it")
        result.state == JobState.TIMED_OUT -> Check("execution", false, "timed out")
        result.state == JobState.CANCELLED -> Check("execution", false, "cancelled")
        result.exitCode == null -> Check("execution", false, "no exit code was received")
        result.exitCode == 0 -> Check("execution", true, "exit 0")
        else -> Check("execution", false, "exit ${result.exitCode}")
    }

    /** True when the model's answer claims a test passed. */
    fun claimsTestsPassed(answer: String): Boolean {
        val lower = answer.lowercase()
        val claims = listOf("tests pass", "all tests pass", "tests passed", "build succeeded", "compiled successfully")
        return claims.any { lower.contains(it) }
    }
}
