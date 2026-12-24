package dev.localmind.platform

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.localmind.tools.browser.BrowserActionGuard
import dev.localmind.tools.browser.BrowserActionPolicy
import dev.localmind.tools.browser.BrowserApprovalStore
import dev.localmind.tools.browser.BrowserSensitivity
import dev.localmind.tools.browser.BrowserController
import dev.localmind.tools.browser.BrowserController.PageState
import dev.localmind.tools.browser.SafeFetcher
import dev.localmind.tools.browser.UrlSafetyValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import kotlin.coroutines.resume

/**
 * Controlled WebView automation.
 *
 * Three rules this file exists to enforce, all from the audit:
 *
 *  1. **One persistent WebViewClient.** Navigation validation and page-finished
 *     handling live in the same client, installed once. Replacing the client
 *     inside `open()` silently dropped `shouldOverrideUrlLoading`, so redirects
 *     after the first page were not validated at all.
 *  2. **Real DOM actions.** The snapshot publishes element ids and keeps the
 *     nodes; click/type act on those nodes only. A stale id is refused with a
 *     reason instead of doing nothing.
 *  3. **No privileged bridge.** Helpers are plain page functions injected after
 *     each load; the model sends an index, never code or a selector.
 */
class WebViewController(
    private val context: Context,
    private val fetcher: SafeFetcher,
    private val approvals: BrowserApprovalStore = BrowserApprovalStore(),
) : BrowserController {

    private val validator = UrlSafetyValidator()

    private var webView: WebView? = null
    private var attached = false
    private var lastElements: List<BrowserController.Element> = emptyList()

    /** Identity of the snapshot the current [lastElements] came from. */
    private var snapshotId: String = ""

    /** Increments on every navigation; a callback from an older load is ignored. */
    private var navigationSeq: Long = 0

    /** Pending load, tagged with the navigation it belongs to. */
    private var pageLoad: PendingLoad? = null

    private data class PendingLoad(val seq: Long, val done: (Boolean) -> Unit)

    override fun isAvailable(): Boolean = true

    override fun isAttached(): Boolean = attached

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureWebView(): WebView = withContext(Dispatchers.Main) {
        webView ?: WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            settings.setSupportMultipleWindows(false)
            settings.loadsImagesAutomatically = true
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW

            // Installed once. Never replaced: replacing it is what disabled
            // navigation validation in the previous version.
            webViewClient = policyClient
            webView = this
        }
    }

    private val policyClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
        ): Boolean {
            val target = request?.url?.toString() ?: return true
            val verdict = validator.validate(target)
            if (!verdict.safe) {
                // The only place a page-initiated redirect can be stopped
                // before it loads. Resolve the pending load so open() never
                // hangs on a blocked hop.
                invalidateSnapshot()
                finishLoad(false)
                return true
            }
            invalidateSnapshot()
            return false
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            // The DOM is gone; any element id from the previous page is stale.
            invalidateSnapshot()
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            // Helpers are installed per load so they exist on every page.
            view?.evaluateJavascript(HELPERS_JS, null)
            finishLoad(true)
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
        ) {
            if (request?.isForMainFrame == true) {
                invalidateSnapshot()
                finishLoad(false)
            }
        }

        override fun onReceivedHttpError(
            view: WebView?,
            request: WebResourceRequest?,
            errorResponse: android.webkit.WebResourceResponse?,
        ) {
            if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 200) >= 400) {
                // A 4xx/5xx main frame still fires onPageFinished; failing here
                // means open() reports the status instead of a blank page.
                invalidateSnapshot()
                finishLoad(false)
            }
        }
    }

    private fun invalidateSnapshot() {
        snapshotId = ""
        lastElements = emptyList()
    }

    private fun finishLoad(ok: Boolean) {
        val pending = pageLoad ?: return
        pageLoad = null
        pending.done(ok)
    }

    override suspend fun open(url: String): Result<PageState> {
        val verdict = validator.validate(url)
        if (!verdict.safe) {
            return Result.failure(SecurityException(verdict.reason ?: "Blocked address"))
        }
        val view = ensureWebView()
        val seq = ++navigationSeq
        invalidateSnapshot()

        val loaded = withContext(Dispatchers.Main) {
            withTimeoutOrNull(LOAD_TIMEOUT_MS) {
                suspendCancellableCoroutine { continuation ->
                    pageLoad = PendingLoad(seq) { ok ->
                        // A callback from an older navigation must not complete
                        // a newer request.
                        if (seq == navigationSeq && continuation.isActive) {
                            continuation.resume(ok)
                        }
                    }
                    view.loadUrl(url)
                    continuation.invokeOnCancellation {
                        if (pageLoad?.seq == seq) pageLoad = null
                    }
                }
            }
        }

        if (loaded == null) {
            // Timeout or cancellation: clear the callback so nothing fires into
            // a dead coroutine later.
            if (pageLoad?.seq == seq) pageLoad = null
            return Result.failure(IllegalStateException("The page did not finish loading within ${LOAD_TIMEOUT_MS / 1000}s"))
        }
        if (!loaded) {
            return Result.failure(IllegalStateException("The page did not load (blocked, or an HTTP error)"))
        }
        attached = true
        return snapshot()
    }

    override suspend fun snapshot(): Result<PageState> {
        val view = webView ?: return Result.failure(IllegalStateException("No page is open"))
        val raw = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                view.evaluateJavascript(SNAPSHOT_JS) { value ->
                    if (continuation.isActive) continuation.resume(value ?: "null")
                }
            }
        }
        return parseSnapshot(view.url ?: "", view.title ?: "", raw)
    }

    override suspend fun click(elementId: String, approvalId: String?): Result<PageState> {
        val index = indexOf(elementId)
            ?: return Result.failure(IllegalArgumentException("Unknown element id $elementId"))
        val element = lastElements.getOrNull(index)
            ?: return Result.failure(IllegalArgumentException("Element $elementId is not on this page"))
        val currentOrigin = webView?.url ?: ""

        // Sensitivity is re-checked immediately before acting, on the element as
        // it is now, not as it was when the approval was requested.
        val requirement = BrowserActionGuard.requirement(BrowserActionPolicy.Action.CLICK, element)
        if (requirement != BrowserActionPolicy.Requirement.ALLOWED) {
            val verdict = approvals.consume(
                id = approvalId,
                origin = currentOrigin,
                snapshotId = snapshotId,
                elementId = elementId,
                action = ACTION_CLICK,
            )
            if (verdict != BrowserApprovalStore.Verdict.Valid) {
                return Result.failure(SecurityException("Click refused: ${verdict.reason}"))
            }
        }
        return act("clickElement($index, ${quote(snapshotId)})", "click on $elementId")
    }

    override suspend fun type(elementId: String, text: String, approvalId: String?): Result<PageState> {
        val index = indexOf(elementId)
            ?: return Result.failure(IllegalArgumentException("Unknown element id $elementId"))
        val element = lastElements.getOrNull(index)
            ?: return Result.failure(IllegalArgumentException("Element $elementId is not on this page"))

        // Typing into a sensitive field is refused at the controller, whatever
        // approval the caller holds.
        if (BrowserActionGuard.sensitivityOf(element) == BrowserSensitivity.SENSITIVE_INPUT) {
            return Result.failure(SecurityException("Refusing to type into a sensitive field"))
        }
        return act("typeInto($index, ${quote(text)}, ${quote(snapshotId)})", "type into $elementId")
    }

    override suspend fun scroll(direction: String, amount: Int): Result<PageState> {
        val delta = if (direction.lowercase() == "up") -amount else amount
        val view = webView ?: return Result.failure(IllegalStateException("No page is open"))
        withContext(Dispatchers.Main) { view.evaluateJavascript("window.scrollBy(0, $delta)", null) }
        return snapshot()
    }

    override suspend fun back(): Result<PageState> {
        val view = webView ?: return Result.failure(IllegalStateException("No page is open"))
        withContext(Dispatchers.Main) { view.goBack() }
        return snapshot()
    }

    override suspend fun reload(): Result<PageState> {
        val view = webView ?: return Result.failure(IllegalStateException("No page is open"))
        withContext(Dispatchers.Main) { view.reload() }
        return snapshot()
    }

    override suspend fun close() {
        withContext(Dispatchers.Main) {
            webView?.let {
                it.loadUrl("about:blank")
                it.destroy()
            }
            webView = null
            attached = false
            invalidateSnapshot()
        }
    }

    /** Runs a DOM action and re-snapshots. A stale id is a refusal, not a no-op. */
    private suspend fun act(js: String, label: String): Result<PageState> {
        val view = webView ?: return Result.failure(IllegalStateException("No page is open"))
        // Bind the page-side token to this snapshot before acting, so an old
        // element list cannot be used after a reload or DOM replacement.
        withContext(Dispatchers.Main) {
            view.evaluateJavascript("window.__lmToken = ${quote(snapshotId)};", null)
        }
        val status = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                view.evaluateJavascript("(function(){ $js })()") { value ->
                    if (continuation.isActive) {
                        continuation.resume(value?.trim()?.trim('"') ?: "error")
                    }
                }
            }
        }
        return when (status) {
            "ok" -> snapshot()
            "stale" -> Result.failure(
                IllegalStateException(
                    "The page changed since the last snapshot, so this $label was not performed. " +
                        "Take a new snapshot and pick an element again.",
                ),
            )
            "missing" -> Result.failure(IllegalArgumentException("That element is no longer on the page"))
            "sensitive" -> Result.failure(SecurityException("Refusing to type into a sensitive field"))
            else -> Result.failure(IllegalStateException("The page refused the action ($status)"))
        }
    }

    private fun indexOf(elementId: String): Int? {
        val index = elementId.removePrefix("e").toIntOrNull() ?: return null
        return index.takeIf { it in lastElements.indices }
    }

    private fun parseSnapshot(url: String, title: String, raw: String): Result<PageState> {
        val payload = runCatching {
            JSONArray(
                raw.trim().removeSurrounding("\"")
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\"),
            )
        }.getOrNull() ?: return Result.failure(IllegalStateException("Could not read the page snapshot"))

        val elements = mutableListOf<BrowserController.Element>()
        val text = StringBuilder()
        for (i in 0 until minOf(payload.length(), MAX_ELEMENTS)) {
            val item = payload.optJSONObject(i) ?: continue
            val label = item.optString("label").take(120)
            val type = item.optString("type")
            elements += BrowserController.Element(
                id = "e$i",
                tag = item.optString("tag"),
                role = item.optString("role").takeIf { it.isNotBlank() },
                label = label,
                editable = item.optBoolean("editable"),
                sensitive = item.optBoolean("sensitive") || type == "password",
            )
            if (label.isNotBlank()) text.appendLine(label)
        }
        lastElements = elements
        snapshotId = approvals.newSnapshotId()
        return Result.success(
            PageState(
                url = url,
                title = title,
                text = text.toString().take(6000),
                elements = elements,
                capturedAt = System.currentTimeMillis(),
                snapshotId = snapshotId,
            ),
        )
    }

    private fun quote(value: String): String = "\"" + value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "") + "\""

    private companion object {
        const val MAX_ELEMENTS = 60
        const val LOAD_TIMEOUT_MS = 20_000L
        const val ACTION_CLICK = "click"

        /** DOM helpers, injected after every load. Plain functions, no bridge. */
        const val HELPERS_JS = """
            window.clickElement = function(index, token) {
              if (token !== window.__lmToken) return 'stale';
              var n = (window.__lmNodes || [])[index];
              if (!n) return 'missing';
              if (!n.isConnected) return 'stale';
              n.click();
              return 'ok';
            };
            window.typeInto = function(index, text, token) {
              if (token !== window.__lmToken) return 'stale';
              var n = (window.__lmNodes || [])[index];
              if (!n) return 'missing';
              if (!n.isConnected) return 'stale';
              var type = (n.getAttribute('type') || '').toLowerCase();
              if (type === 'password') return 'sensitive';
              n.focus();
              n.value = text;
              n.dispatchEvent(new Event('input', { bubbles: true }));
              n.dispatchEvent(new Event('change', { bubbles: true }));
              return 'ok';
            };
        """

        /**
         * Publishes interactive elements and keeps their nodes on the page, so
         * click/type act on exactly what was shown. No selectors travel from the
         * model and no page HTML travels back.
         */
        val SNAPSHOT_JS = """
            (function() {
              var nodes = document.querySelectorAll('a,button,input,select,textarea,[role=button],[role=link]');
              var kept = [];
              var out = [];
              for (var i = 0; i < nodes.length && out.length < 60; i++) {
                var n = nodes[i];
                if (!n.offsetParent) continue;
                var type = (n.getAttribute('type') || '').toLowerCase();
                var label = (n.innerText || n.value || n.getAttribute('aria-label') ||
                             n.getAttribute('placeholder') || n.name || '').trim();
                if (!label && !type) continue;
                out.push({
                  tag: n.tagName.toLowerCase(),
                  type: type,
                  role: n.getAttribute('role') || '',
                  label: label,
                  editable: (n.tagName === 'INPUT' || n.tagName === 'TEXTAREA' || n.isContentEditable) && type !== 'submit',
                  sensitive: type === 'password' || /otp|cvv|card|upi|pin|secret/i.test(label)
                });
                kept.push(n);
              }
              window.__lmNodes = kept;
              // The token is the random snapshot id handed in by the controller;
              // it is set by Kotlin after this snapshot returns.
              window.__lmToken = window.__lmToken || '';
              return JSON.stringify(out);
            })();
        """
    }
}
