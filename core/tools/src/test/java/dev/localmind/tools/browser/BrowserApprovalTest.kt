package dev.localmind.tools.browser

import dev.localmind.tools.browser.BrowserController.Element
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserApprovalTest {

    private fun element(
        id: String = "e0",
        label: String,
        tag: String = "button",
        sensitive: Boolean = false,
    ) = Element(
        id = id,
        tag = tag,
        role = null,
        label = label,
        editable = tag == "input",
        sensitive = sensitive,
    )

    // --- classification -----------------------------------------------------

    @Test
    fun `a password field is a sensitive input`() {
        val field = element(label = "Password", tag = "input")
        assertEquals(BrowserSensitivity.SENSITIVE_INPUT, BrowserActionGuard.sensitivityOf(field))
    }

    @Test
    fun `an otp field is a sensitive input even without the type flag`() {
        val field = element(label = "Enter the 6 digit OTP", tag = "input")
        assertEquals(BrowserSensitivity.SENSITIVE_INPUT, BrowserActionGuard.sensitivityOf(field))
    }

    @Test
    fun `a custom authentication field is caught by its label`() {
        val field = element(label = "Recovery code", tag = "input")
        assertEquals(BrowserSensitivity.SENSITIVE_INPUT, BrowserActionGuard.sensitivityOf(field))
    }

    @Test
    fun `a card field is sensitive`() {
        assertEquals(
            BrowserSensitivity.SENSITIVE_INPUT,
            BrowserActionGuard.sensitivityOf(element(label = "Card number", tag = "input")),
        )
    }

    @Test
    fun `a submit button is a risky action`() {
        assertEquals(
            BrowserSensitivity.RISKY_ACTION,
            BrowserActionGuard.sensitivityOf(element(label = "Submit application")),
        )
    }

    @Test
    fun `a pay button is a risky action`() {
        assertEquals(
            BrowserSensitivity.RISKY_ACTION,
            BrowserActionGuard.sensitivityOf(element(label = "Pay now")),
        )
    }

    @Test
    fun `an ordinary link is normal`() {
        assertEquals(
            BrowserSensitivity.NORMAL,
            BrowserActionGuard.sensitivityOf(element(label = "Read the docs", tag = "a")),
        )
    }

    // --- requirements -------------------------------------------------------

    @Test
    fun `typing into a sensitive field is blocked, not merely confirmed`() {
        val field = element(label = "Password", tag = "input")
        assertEquals(
            BrowserActionPolicy.Requirement.BLOCKED,
            BrowserActionGuard.requirement(BrowserActionPolicy.Action.TYPE, field),
        )
    }

    @Test
    fun `clicking a risky action needs confirmation`() {
        val submit = element(label = "Submit")
        assertEquals(
            BrowserActionPolicy.Requirement.USER_CONFIRMATION,
            BrowserActionGuard.requirement(BrowserActionPolicy.Action.CLICK, submit),
        )
    }

    @Test
    fun `clicking a normal link is allowed`() {
        val link = element(label = "Next page", tag = "a")
        assertEquals(
            BrowserActionPolicy.Requirement.ALLOWED,
            BrowserActionGuard.requirement(BrowserActionPolicy.Action.CLICK, link),
        )
    }

    // --- approval tokens ----------------------------------------------------

    private val store = BrowserApprovalStore(clock = { 1_000L }, ttlMs = 60_000)

    @Test
    fun `an approval is valid once for its exact target`() {
        val approval = store.issue("https://example.com", "snap1", "e3", "click")
        assertEquals(
            BrowserApprovalStore.Verdict.Valid,
            store.consume(approval.id, "https://example.com", "snap1", "e3", "click"),
        )
    }

    @Test
    fun `an approval cannot be reused`() {
        val approval = store.issue("https://example.com", "snap1", "e3", "click")
        store.consume(approval.id, "https://example.com", "snap1", "e3", "click")
        assertEquals(
            BrowserApprovalStore.Verdict.AlreadyUsed,
            store.consume(approval.id, "https://example.com", "snap1", "e3", "click"),
        )
    }

    @Test
    fun `an approval does not carry across origins`() {
        val approval = store.issue("https://example.com", "snap1", "e3", "click")
        assertEquals(
            BrowserApprovalStore.Verdict.WrongOrigin,
            store.consume(approval.id, "https://evil.example", "snap1", "e3", "click"),
        )
    }

    @Test
    fun `an approval does not survive a new snapshot`() {
        val approval = store.issue("https://example.com", "snap1", "e3", "click")
        assertEquals(
            BrowserApprovalStore.Verdict.StaleSnapshot,
            store.consume(approval.id, "https://example.com", "snap2", "e3", "click"),
        )
    }

    @Test
    fun `an approval is bound to the element`() {
        val approval = store.issue("https://example.com", "snap1", "e3", "click")
        assertEquals(
            BrowserApprovalStore.Verdict.WrongElement,
            store.consume(approval.id, "https://example.com", "snap1", "e4", "click"),
        )
    }

    @Test
    fun `an approval is bound to the action`() {
        val approval = store.issue("https://example.com", "snap1", "e3", "click")
        assertEquals(
            BrowserApprovalStore.Verdict.WrongAction,
            store.consume(approval.id, "https://example.com", "snap1", "e3", "type"),
        )
    }

    @Test
    fun `an expired approval is refused`() {
        var now = 1_000L
        val expiring = BrowserApprovalStore(clock = { now }, ttlMs = 10)
        val approval = expiring.issue("https://example.com", "snap1", "e3", "click")
        now += 20
        assertEquals(
            BrowserApprovalStore.Verdict.Expired,
            expiring.consume(approval.id, "https://example.com", "snap1", "e3", "click"),
        )
    }

    @Test
    fun `a missing approval is reported as missing`() {
        assertEquals(
            BrowserApprovalStore.Verdict.Missing,
            store.consume(null, "https://example.com", "snap1", "e3", "click"),
        )
    }

    @Test
    fun `snapshot ids are random, not derived from the page`() {
        val a = store.newSnapshotId()
        val b = store.newSnapshotId()
        assertNotEquals(a, b)
        assertTrue(a.length >= 32)
    }
}
