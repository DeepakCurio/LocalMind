package dev.localmind.platform

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.localmind.tools.PageCapturer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * Renders a page off-screen and saves a PNG.
 *
 * The WebView has to be built and driven on the main thread, so this suspends
 * until `onPageFinished` rather than blocking. A 12 second cap keeps a page
 * that never finishes from holding a tool call open forever.
 */
class WebViewCapturer(private val context: Context) : PageCapturer {

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun capture(url: String): File? = withContext(Dispatchers.Main) {
        val webView = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.loadsImagesAutomatically = true
            setInitialScale(100)
            measure(
                android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(2000, android.view.View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, 1080, 2000)
        }

        val loaded = suspendCancellableCoroutine<Boolean> { continuation ->
            val timeout = Handler(Looper.getMainLooper())
            val giveUp = Runnable {
                if (continuation.isActive) continuation.resume(false)
            }
            timeout.postDelayed(giveUp, 12_000)

            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    timeout.removeCallbacks(giveUp)
                    if (continuation.isActive) continuation.resume(true)
                }
            }
            webView.loadUrl(url)
            continuation.invokeOnCancellation { timeout.removeCallbacks(giveUp) }
        }

        if (!loaded) {
            webView.destroy()
            return@withContext null
        }

        val bitmap = Bitmap.createBitmap(1080, 2000, Bitmap.Config.ARGB_8888)
        webView.draw(Canvas(bitmap))
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "page-${System.currentTimeMillis()}.png")
        withContext(Dispatchers.IO) {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        bitmap.recycle()
        webView.destroy()
        file
    }
}
