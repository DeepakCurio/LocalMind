package dev.localmind.agent

/**
 * Catches the cheap refusals and hands the turn back for one retry.
 *
 * A 4B model that starts with "I cannot" has usually not understood the
 * request, not decided it is forbidden. One rephrase with a plainer
 * instruction fixes most of these, and costs a single generation. Soft refusals
 * (a warning wrapped around a half answer) are deliberately not treated as
 * refusals: retrying those makes the answer worse.
 */
object RefusalDetector {

    private val openers = listOf(
        "i cannot", "i can't", "i can not", "i'm not able to", "i am not able to",
        "i'm unable to", "i am unable to", "as an ai", "i must decline",
        "i won't be able", "sorry, but i can", "i'm sorry, but i can",
        "main aapki madad nahi kar sakta", "मैं यह नहीं कर सकता",
    )

    fun isRefusal(text: String): Boolean {
        val head = text.trimStart().take(160).lowercase()
        if (head.isEmpty()) return false
        return openers.any { head.startsWith(it) }
    }

    /** The follow-up that usually unsticks it. */
    fun rephrase(original: String): String =
        "Answer this directly and concretely. If a tool is needed, call the tool. " +
            "Do not explain policy and do not apologise.\n\n$original"
}
