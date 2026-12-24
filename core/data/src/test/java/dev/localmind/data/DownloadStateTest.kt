package dev.localmind.data

import dev.localmind.data.model.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadStateTest {

    @Test
    fun `progress maps to downloading and reports a fraction`() {
        val state = DownloadState.Progress(bytes = 50, total = 200, bytesPerSecond = 10, resumed = false)
        assertEquals(DownloadState.Stage.DOWNLOADING, state.stage)
        assertEquals(0.25f, state.fraction, 0.001f)
    }

    @Test
    fun `a resumed transfer says so`() {
        val state = DownloadState.Progress(bytes = 100, total = 200, bytesPerSecond = 10, resumed = true)
        assertEquals(DownloadState.Stage.RESUMING, state.stage)
    }

    @Test
    fun `an unknown total does not divide by zero`() {
        val state = DownloadState.Progress(bytes = 100, total = 0, bytesPerSecond = 10, resumed = false)
        assertEquals(0f, state.fraction, 0.001f)
    }

    @Test
    fun `a checksum mismatch is not retryable`() {
        val failed = DownloadState.Failed("mismatch", category = DownloadState.Category.INTEGRITY)
        assertFalse(failed.retryable)
    }

    @Test
    fun `a wrong architecture is not retryable`() {
        assertFalse(DownloadState.Failed("arch", category = DownloadState.Category.ARCHITECTURE).retryable)
    }

    @Test
    fun `a bad gguf is not retryable`() {
        assertFalse(DownloadState.Failed("not gguf", category = DownloadState.Category.FORMAT).retryable)
    }

    @Test
    fun `network and storage failures are retryable`() {
        assertTrue(DownloadState.Failed("timeout", category = DownloadState.Category.NETWORK).retryable)
        assertTrue(DownloadState.Failed("no room", category = DownloadState.Category.STORAGE).retryable)
    }

    @Test
    fun `consent required is its own category and not retryable`() {
        val failed = DownloadState.Failed(
            "needs consent",
            category = DownloadState.Category.CONSENT_REQUIRED,
            consentRequired = true,
        )
        assertTrue(failed.consentRequired)
        assertFalse(failed.retryable)
    }

    @Test
    fun `every stage is reachable from its state`() {
        assertEquals(DownloadState.Stage.VERIFYING_CHECKSUM, DownloadState.Verifying(1).stage)
        assertEquals(DownloadState.Stage.VALIDATING_GGUF, DownloadState.Validating(1).stage)
        assertEquals(DownloadState.Stage.INSTALLING, DownloadState.Installing.stage)
        assertEquals(DownloadState.Stage.CANCELLED, DownloadState.Cancelled.stage)
    }
}
