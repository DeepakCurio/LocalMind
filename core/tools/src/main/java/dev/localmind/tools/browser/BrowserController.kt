package dev.localmind.tools.browser

/**
 * The contract for controlled browsing.
 *
 * Automation is deliberately not a set of "run this JavaScript" calls. The
 * controller exposes a snapshot with stable element ids, and actions address
 * those ids. That way the model never has to guess a CSS selector, and the
 * implementation can refuse an action on an element it did not publish.
 */
interface BrowserController {

    data class Element(
        val id: String,
        val tag: String,
        val role: String?,
        val label: String,
        val editable: Boolean,
        val sensitive: Boolean,
    )

    data class PageState(
        val url: String,
        val title: String,
        val text: String,
        val elements: List<Element>,
        val capturedAt: Long,
        /**
         * Identity of this page state. Random, not derived from the URL or the
         * element count: two states can look identical, and an element index
         * that still resolves is not proof that it is the same element.
         */
        val snapshotId: String,
    )

    fun isAvailable(): Boolean

    suspend fun open(url: String): Result<PageState>

    suspend fun snapshot(): Result<PageState>

    /** [approvalId] is required when the element is classified as risky. */
    suspend fun click(elementId: String, approvalId: String? = null): Result<PageState>

    /** Typing into a sensitive field is refused regardless of approval. */
    suspend fun type(elementId: String, text: String, approvalId: String? = null): Result<PageState>

    suspend fun scroll(direction: String, amount: Int): Result<PageState>

    suspend fun back(): Result<PageState>

    suspend fun reload(): Result<PageState>

    suspend fun close()

    /** True while a page is loaded and the agent controls it. */
    fun isAttached(): Boolean
}

/**
 * What the agent is allowed to do on a page.
 *
 * Signing in, submitting a form, uploading, downloading or paying all require a
 * tap from the user. The model cannot see a password field's value, and the
 * controller refuses to type into one.
 */
object BrowserActionPolicy {

    enum class Action { OPEN, READ, CLICK, TYPE, SCROLL, NAVIGATE, DOWNLOAD, UPLOAD, SUBMIT }

    enum class Requirement { ALLOWED, USER_CONFIRMATION, BLOCKED }

    private val sensitiveHints = listOf(
        "password", "passwd", "otp", "one-time", "cvv", "cvc", "card", "creditcard",
        "credit-card", "iban", "upi", "pin", "secret", "token", "recovery",
    )

    fun isSensitiveElement(element: BrowserController.Element): Boolean {
        if (element.sensitive) return true
        val haystack = "${element.label} ${element.role.orEmpty()}".lowercase()
        return sensitiveHints.any { haystack.contains(it) }
    }

    fun requirement(action: Action, element: BrowserController.Element?): Requirement = when (action) {
        Action.OPEN, Action.READ, Action.SCROLL, Action.NAVIGATE -> Requirement.ALLOWED
        Action.CLICK -> if (element != null && isSensitiveElement(element)) {
            Requirement.USER_CONFIRMATION
        } else {
            Requirement.ALLOWED
        }
        Action.TYPE -> if (element == null || isSensitiveElement(element)) {
            Requirement.BLOCKED
        } else {
            Requirement.ALLOWED
        }
        Action.SUBMIT, Action.UPLOAD, Action.DOWNLOAD -> Requirement.USER_CONFIRMATION
    }

    /** Human-readable reason shown on the approval card. */
    fun reason(action: Action): String = when (action) {
        Action.SUBMIT -> "The agent wants to submit a form on this page."
        Action.UPLOAD -> "The agent wants to upload a file to this site."
        Action.DOWNLOAD -> "The agent wants to download a file."
        Action.CLICK -> "The agent wants to click something that looks sensitive."
        else -> "The agent wants to act on this page."
    }
}
