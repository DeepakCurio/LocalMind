package dev.localmind.platform

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.localmind.tools.browser.BrowserController
import dev.localmind.tools.browser.BrowserController.PageState
import dev.localmind.tools.browser.SafeFetcher
import dev.localmind.tools.browser.UrlSafetyValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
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
) : BrowserController {

    private val validator = UrlSafetyValidator()

    private var webView: WebView? = null
    private var attached = false
    private var lastElements: List<BrowserController.Element> = emptyList()
    private var snapshotToken: String = ""

    /** Resolved by the persistent client when the main frame finishes or fails. */
    private var pageLoad: ((Boolean) -> Unit)? = null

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
                // before it loads.
                pageLoad?.invoke(false)
                pageLoad = null
                return true
            }
            return false
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            // Helpers are installed per load so they exist on every page.
            view?.evaluateJavascript(HELPERS_JS, null)
            pageLoad?.invoke(true)
            pageLoad = null
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
        ) {
            if (request?.isForMainFrame == true) {
                pageLoad?.invoke(false)
                pageLoad = null
            }
        }
    }

    override suspend fun open(url: String): Result<PageState> {
        val verdict = validator.validate(url)
        if (!verdict.safe) {
            return Result.failure(SecurityException(verdict.reason ?: "Blocked address"))
        }
        val view = ensureWebView()
        val loaded = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                pageLoad = { ok -> if (continuation.isActive) continuation.resume(ok) }
                view.loadUrl(url)
                continuation.invokeOnCancellation { pageLoad = null }
            }
        }
        if (!loaded) {
            return Result.failure(IllegalStateException("The page did not load (blocked or unreachable)"))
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

    override suspend fun click(elementId: String): Result<PageState> {
        val index = indexOf(elementId)
            ?: return Result.failure(IllegalArgumentException("Unknown element id $elementId"))
        return act("clickElement($index, ${quote(snapshotToken)})", "click on $elementId")
    }

    override suspend fun type(elementId: String, text: String): Result<PageState> {
        val index = indexOf(elementId)
            ?: return Result.failure(IllegalArgumentException("Unknown element id $elementId"))
        val element = lastElements.getOrNull(index)
            ?: return Result.failure(IllegalArgumentException("Element $elementId is not on this page"))
        if (element.sensitive) {
            // Refused at the controller, not only by policy.
            return Result.failure(SecurityException("Refusing to type into a sensitive field"))
        }
        return act("typeInto($index, ${quote(text)}, ${quote(snapshotToken)})", "type into $elementId")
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
            lastElements = emptyList()
            snapshotToken = ""
        }
    }

    /** Runs a DOM action and re-snapshots. A stale id is a refusal, not a no-op. */
    private suspend fun act(js: String, label: String): Result<PageState> {
        val view = webView ?: return Result.failure(IllegalStateException("No page is open"))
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
        snapshotToken = "$url#${elements.size}"
        return Result.success(
            PageState(
                url = url,
                title = title,
                text = text.toString().take(6000),
                elements = elements,
                capturedAt = System.currentTimeMillis(),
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
              window.__lmToken = location.href + '#' + kept.length;
              return JSON.stringify(out);
            })();
        """
    }
}
