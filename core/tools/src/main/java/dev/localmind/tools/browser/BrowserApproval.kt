package dev.localmind.tools.browser

import dev.localmind.tools.browser.BrowserController.Element
import java.security.SecureRandom
import java.util.UUID

/**
 * What a page element is, and what the agent may do to it.
 *
 * Classification is deliberately blunt: an input whose label or name mentions
 * a password, OTP, card, PIN or recovery code is never typed into, whatever the
 * model claims. A control whose label reads like submit / pay / delete / send is
 * a risky action and needs an approval bound to *this* element on *this* page.
 */
enum class BrowserSensitivity {
    NORMAL,

    /** Typing is refused outright. */
    SENSITIVE_INPUT,

    /** Allowed only with a one-time approval for this element and snapshot. */
    RISKY_ACTION,
}

object BrowserActionGuard {

    private val sensitiveInputHints = listOf(
        "password", "passwd", "passcode", "otp", "one-time", "onetime", "2fa", "mfa",
        "cvv", "cvc", "card number", "credit", "debit", "iban", "upi", "pin",
        "secret", "token", "recovery", "security code", "account number",
        "routing", "ssn", "aadhaar", "aadhar", "pan ", "passport",
    )

    private val riskyActionHints = listOf(
        "submit", "send", "publish", "post", "delete", "remove", "pay", "buy",
        "purchase", "checkout", "order", "confirm", "transfer", "upload",
        "subscribe", "unsubscribe", "sign in", "sign up", "log in", "login",
        "log out", "logout", "authorize", "grant", "allow", "install", "cancel",
    )

    fun sensitivityOf(element: Element): BrowserSensitivity {
        val haystack = "${element.label} ${element.role.orEmpty()} ${element.tag}".lowercase()
        if (element.sensitive) return BrowserSensitivity.SENSITIVE_INPUT
        if (sensitiveInputHints.any { haystack.contains(it) }) return BrowserSensitivity.SENSITIVE_INPUT
        if (riskyActionHints.any { haystack.contains(it) }) return BrowserSensitivity.RISKY_ACTION
        return BrowserSensitivity.NORMAL
    }

    fun requirement(action: BrowserActionPolicy.Action, element: Element?): BrowserActionPolicy.Requirement {
        if (element == null) {
            return if (action == BrowserActionPolicy.Action.TYPE) {
                BrowserActionPolicy.Requirement.BLOCKED
            } else {
                BrowserActionPolicy.Requirement.USER_CONFIRMATION
            }
        }
        return when (sensitivityOf(element)) {
            BrowserSensitivity.SENSITIVE_INPUT ->
                if (action == BrowserActionPolicy.Action.TYPE) {
                    BrowserActionPolicy.Requirement.BLOCKED
                } else {
                    BrowserActionPolicy.Requirement.USER_CONFIRMATION
                }

            BrowserSensitivity.RISKY_ACTION -> BrowserActionPolicy.Requirement.USER_CONFIRMATION
            BrowserSensitivity.NORMAL ->
                if (action == BrowserActionPolicy.Action.TYPE || action == BrowserActionPolicy.Action.CLICK) {
                    BrowserActionPolicy.Requirement.ALLOWED
                } else {
                    BrowserActionPolicy.Requirement.USER_CONFIRMATION
                }
        }
    }

    fun describe(element: Element): String = when (sensitivityOf(element)) {
        BrowserSensitivity.SENSITIVE_INPUT -> "sensitive field: typing is refused"
        BrowserSensitivity.RISKY_ACTION -> "risky action: needs your approval"
        BrowserSensitivity.NORMAL -> "normal"
    }
}

/**
 * One approval for one action on one element of one page state.
 *
 * Bound to the origin, the snapshot id, the element id and the action, so an
 * approval cannot be reused on a different page, a different element, or after
 * the page changed. Short-lived and one-shot.
 */
data class BrowserApproval(
    val id: String,
    val origin: String,
    val snapshotId: String,
    val elementId: String,
    val action: String,
    val issuedAt: Long,
    val expiresAt: Long,
)

class BrowserApprovalStore(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = 120_000,
) {

    private val issued = mutableMapOf<String, BrowserApproval>()
    private val used = mutableSetOf<String>()
    private val random = SecureRandom()

    fun issue(origin: String, snapshotId: String, elementId: String, action: String): BrowserApproval {
        val now = clock()
        val approval = BrowserApproval(
            id = newId(),
            origin = origin,
            snapshotId = snapshotId,
            elementId = elementId,
            action = action,
            issuedAt = now,
            expiresAt = now + ttlMs,
        )
        issued[approval.id] = approval
        return approval
    }

    fun consume(
        id: String?,
        origin: String,
        snapshotId: String,
        elementId: String,
        action: String,
    ): Verdict {
        if (id == null) return Verdict.Missing
        if (id in used) return Verdict.AlreadyUsed
        val approval = issued[id] ?: return Verdict.Unknown
        if (clock() > approval.expiresAt) {
            issued.remove(id)
            return Verdict.Expired
        }
        if (approval.origin != origin) return Verdict.WrongOrigin
        if (approval.snapshotId != snapshotId) return Verdict.StaleSnapshot
        if (approval.elementId != elementId) return Verdict.WrongElement
        if (approval.action != action) return Verdict.WrongAction
        used += id
        issued.remove(id)
        return Verdict.Valid
    }

    fun clear() {
        issued.clear()
        used.clear()
    }

    private fun newId(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    sealed interface Verdict {
        data object Valid : Verdict
        data object Missing : Verdict
        data object Unknown : Verdict
        data object AlreadyUsed : Verdict
        data object Expired : Verdict
        data object WrongOrigin : Verdict
        data object StaleSnapshot : Verdict
        data object WrongElement : Verdict
        data object WrongAction : Verdict

        val reason: String
            get() = when (this) {
                Valid -> "valid"
                Missing -> "this action needs your approval"
                Unknown -> "no approval was issued for this action"
                AlreadyUsed -> "this approval was already used"
                Expired -> "the approval expired"
                WrongOrigin -> "the approval was issued for a different site"
                StaleSnapshot -> "the page changed after the approval"
                WrongElement -> "the approval was for a different element"
                WrongAction -> "the approval was for a different action"
            }
    }

    /** Random ids, not URL + count: two page states can look identical. */
    fun newSnapshotId(): String = UUID.randomUUID().toString()
}
