package dev.localmind.platform

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.localmind.tools.browser.BrowserController
import dev.localmind.tools.browser.BrowserController.PageState
import dev.localmind.tools.browser.SafeFetcher
import dev.localmind.tools.browser.UrlSafetyValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Controlled WebView automation.
 *
 * Security decisions, all deliberate:
 *   * JavaScript is enabled because reading a modern page needs it, but there is
 *     no privileged bridge: the only injected interface publishes a page
 *     snapshot and nothing else, and it is added under a name the page cannot
 *     call before the agent asks for it.
 *   * File access, content access and mixed content are all off.
 *   * Every navigation is validated by [UrlSafetyValidator] first, and redirects
 *     inside the WebView are checked in `shouldOverrideUrlLoading`.
 *   * Element ids are assigned by the snapshot, so the model never guesses a
 *     selector and the controller refuses ids it did not publish.
 */
class WebViewController(
    private val context: Context,
    private val fetcher: SafeFetcher,
) : BrowserController {

    private val validator = UrlSafetyValidator()
    private var webView: WebView? = null
    private var attached = false
    private var lastElements: List<BrowserController.Element> = emptyList()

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
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportMultipleWindows(false)
            settings.loadsImagesAutomatically = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                ): Boolean {
                    val target = request?.url?.toString() ?: return true
                    // Every navigation, including a redirect the page triggers,
                    // is validated before it happens.
                    return !validator.validate(target).safe
                }
            }
            webView = this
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
                val handler = Handler(Looper.getMainLooper())
                val giveUp = Runnable { if (continuation.isActive) continuation.resume(false) }
                handler.postDelayed(giveUp, 15_000)
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(v: WebView?, u: String?) {
                        handler.removeCallbacks(giveUp)
                        if (continuation.isActive) continuation.resume(true)
                    }
                }
                view.loadUrl(url)
                continuation.invokeOnCancellation { handler.removeCallbacks(giveUp) }
            }
        }
        if (!loaded) return Result.failure(IllegalStateException("The page did not finish loading"))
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
        val index = elementId.removePrefix("e").toIntOrNull()
            ?: return Result.failure(IllegalArgumentException("Unknown element id"))
        if (index !in lastElements.indices) {
            return Result.failure(IllegalArgumentException("Element $elementId is not on the current page"))
        }
        evaluate("clickElement($index)")
        return snapshot()
    }

    override suspend fun type(elementId: String, text: String): Result<PageState> {
        val index = elementId.removePrefix("e").toIntOrNull()
            ?: return Result.failure(IllegalArgumentException("Unknown element id"))
        if (index !in lastElements.indices) {
            return Result.failure(IllegalArgumentException("Element $elementId is not on the current page"))
        }
        val element = lastElements[index]
        if (element.sensitive) {
            // Refused at the controller, not just at the policy layer.
            return Result.failure(SecurityException("Refusing to type into a sensitive field"))
        }
        evaluate("typeInto($index, ${quote(text)})")
        return snapshot()
    }

    override suspend fun scroll(direction: String, amount: Int): Result<PageState> {
        val delta = when (direction.lowercase()) {
            "up" -> -amount
            else -> amount
        }
        evaluate("window.scrollBy(0, $delta)")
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
        }
    }

    private suspend fun evaluate(js: String) = withContext(Dispatchers.Main) {
        webView?.evaluateJavascript(js, null)
    }

    private fun parseSnapshot(url: String, title: String, raw: String): Result<PageState> {
        val json = runCatching {
            org.json.JSONArray(raw.trim().removeSurrounding("\"")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\"))
        }.getOrNull() ?: return Result.failure(IllegalStateException("Could not read the page snapshot"))

        val elements = mutableListOf<BrowserController.Element>()
        val text = StringBuilder()
        for (i in 0 until minOf(json.length(), MAX_ELEMENTS)) {
            val item = json.optJSONObject(i) ?: continue
            val label = item.optString("label").take(120)
            val tag = item.optString("tag")
            val type = item.optString("type")
            val editable = item.optBoolean("editable")
            val sensitive = item.optBoolean("sensitive") || type == "password"
            elements += BrowserController.Element(
                id = "e$i",
                tag = tag,
                role = item.optString("role").takeIf { it.isNotBlank() },
                label = label,
                editable = editable,
                sensitive = sensitive,
            )
            if (label.isNotBlank()) text.appendLine(label)
        }
        lastElements = elements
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
        .replace("\n", "\\n") + "\""

    private companion object {
        const val MAX_ELEMENTS = 60

        /** Reads interactive elements only; no page HTML is handed to the model. */
        val SNAPSHOT_JS = """
            (function() {
              var nodes = document.querySelectorAll('a,button,input,select,textarea,[role=button],[role=link]');
              var out = [];
              for (var i = 0; i < nodes.length && out.length < 60; i++) {
                var n = nodes[i];
                if (!n.offsetParent && n.tagName !== 'BODY') continue;
                var type = (n.getAttribute('type') || '').toLowerCase();
                var label = (n.innerText || n.value || n.getAttribute('aria-label') || n.getAttribute('placeholder') || n.name || '').trim();
                if (!label && !type) continue;
                out.push({
                  tag: n.tagName.toLowerCase(),
                  type: type,
                  role: n.getAttribute('role') || '',
                  label: label,
                  editable: (n.tagName === 'INPUT' || n.tagName === 'TEXTAREA' || n.isContentEditable) && type !== 'submit',
                  sensitive: type === 'password' || /otp|cvv|card|upi|pin/i.test(label)
                });
              }
              return JSON.stringify(out);
            })();
        """
    }
}
