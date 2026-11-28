// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.cardnotifications

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.MainThread
import androidx.annotation.VisibleForTesting
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import com.ichi2.anki.ViewerResourceHandler
import com.ichi2.anki.pages.PostRequestBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject
import timber.log.Timber
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Draws a card to a [Bitmap], with the HTML and the web engine used by the study screen.
 *
 * A notification can't contain a [WebView]: the card is drawn by a [WebView] which is never
 * attached to a window, then copied to a bitmap displayed by the notification.
 *
 * The page is loaded like in the study screen: same base URL, media served by
 * [ViewerResourceHandler], same `onPageFinished()` hook (MathJax typesetting, image resizing).
 * The bitmap is taken once images, fonts and MathJax are ready.
 *
 * The page is laid out with the width of the notification. If the card is taller than the space
 * available, it is first zoomed out (down to [Request.minZoom]), then cropped: around the answer
 * for the back of the card, like the study screen which scrolls to the answer.
 */
class CardBitmapRenderer(
    private val context: Context,
) {
    /**
     * @param widthPx width of the bitmap, the page is laid out with this width
     * @param maxHeightPx maximum height of the bitmap. Shorter cards produce shorter bitmaps
     * @param backgroundColor color behind the page, if the card CSS has no background
     * @param scrollToAnswer whether to keep the answer visible if the card must be cropped
     * @param cornerRadiusPx radius of the rounded corners of the bitmap
     */
    data class Request(
        val html: String,
        val widthPx: Int,
        val maxHeightPx: Int,
        val backgroundColor: Int,
        val scrollToAnswer: Boolean,
        val cornerRadiusPx: Float,
        val minZoom: Float = 0.75f,
    )

    /** @return the bitmap of the card, or `null` if the card could not be drawn */
    @MainThread
    suspend fun render(request: Request): Bitmap? =
        try {
            withTimeoutOrNull(RENDER_TIMEOUT) { renderPage(request) }
                ?: null.also { Timber.w("card rendering timed out") }
        } catch (e: Exception) {
            Timber.w(e, "card rendering failed")
            null
        }

    @SuppressLint("SetJavaScriptEnabled")
    @MainThread
    private suspend fun renderPage(request: Request): Bitmap? {
        val pageLoaded = CompletableDeferred<Unit>()
        val webView = WebView(context)
        try {
            with(webView.settings) {
                // same as the study screen
                textZoom = 100
                javaScriptEnabled = true
                allowFileAccess = true
                domStorageEnabled = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                loadWithOverviewMode = true
                // a picture of the card can't play sounds or videos
                mediaPlaybackRequiresUserGesture = true
            }
            webView.isVerticalScrollBarEnabled = false
            webView.isHorizontalScrollBarEnabled = false
            webView.setBackgroundColor(Color.TRANSPARENT)
            webView.webViewClient = NotificationCardWebViewClient(ViewerResourceHandler(context), pageLoaded)
            // type-answer.js expects the keyboard interface of the study screen (TypeAnswerWebView)
            webView.addJavascriptInterface(NoOpKeyboard(), "AnkiDroidKeyboard")

            webView.layoutTo(request.widthPx, request.maxHeightPx)
            webView.loadDataWithBaseURL(PostRequestBridge.BASE_URL, request.html, "text/html", null, null)
            pageLoaded.await()

            // run the hooks of the card template, as the study screen does once the page is loaded
            webView.evaluate("onPageFinished();")
            var metrics = webView.waitUntilReady()
            val density = metrics?.devicePixelRatio ?: context.resources.displayMetrics.density

            fun contentHeightPx(metrics: PageMetrics?) = metrics?.let { ceil(it.contentHeight * density).toInt() } ?: request.maxHeightPx

            // Zoom out tall cards: the page is laid out wider, and the bitmap is scaled down.
            // This is the effect of a CSS zoom, without depending on how the WebView measures zoomed elements.
            var scale = 1f
            var layoutWidth = request.widthPx
            val naturalHeight = contentHeightPx(metrics)
            if (naturalHeight > request.maxHeightPx) {
                scale = max(request.minZoom, request.maxHeightPx.toFloat() / naturalHeight)
                layoutWidth = (request.widthPx / scale).roundToInt()
                webView.layoutTo(layoutWidth, (request.maxHeightPx / scale).roundToInt())
                webView.waitForFrames()
                metrics = webView.measure() ?: metrics
            }

            // Draw the whole card, then crop the bitmap: a detached WebView draws its whole layout,
            // which avoids depending on scrolling.
            val maxDrawnHeight = (request.maxHeightPx * MAX_DRAWN_HEIGHT_FACTOR / scale).roundToInt()
            val layoutHeight = contentHeightPx(metrics).coerceIn(1, maxDrawnHeight)
            webView.layoutTo(layoutWidth, layoutHeight)
            webView.waitForFrames()
            delay(SETTLE_DELAY)

            val bitmapHeight = (layoutHeight * scale).roundToInt().coerceAtLeast(1)
            var full = webView.drawToBitmap(request.widthPx, bitmapHeight, scale, request.backgroundColor)
            if (isUniform(full)) {
                // The first draw may happen before the page is composited: retry once
                Timber.d("blank card bitmap, retrying")
                full.recycle()
                delay(RETRY_DELAY)
                full = webView.drawToBitmap(request.widthPx, bitmapHeight, scale, request.backgroundColor)
                if (isUniform(full)) {
                    Timber.w("card bitmap is blank")
                    full.recycle()
                    return null
                }
            }

            val answerTopPx = metrics?.answerTop?.takeIf { it >= 0 }?.let { (it * density * scale).roundToInt() }
            val cropTop =
                cropTop(
                    contentHeight = full.height,
                    maxHeight = request.maxHeightPx,
                    focusTop = if (request.scrollToAnswer) answerTopPx else null,
                    margin = (FOCUS_MARGIN_DP * density).roundToInt(),
                )
            return finish(full, cropTop, request, density)
        } finally {
            webView.stopLoading()
            webView.destroy()
        }
    }

    /** Crops [full] to the maximum height, fades the cropped edges, and rounds the corners */
    private fun finish(
        full: Bitmap,
        cropTop: Int,
        request: Request,
        density: Float,
    ): Bitmap {
        val height = min(full.height, request.maxHeightPx)
        val result = createBitmap(full.width, height)
        val canvas = Canvas(result)
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    BitmapShader(full, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                        setLocalMatrix(android.graphics.Matrix().apply { setTranslate(0f, -cropTop.toFloat()) })
                    }
            }
        val bounds = RectF(0f, 0f, result.width.toFloat(), result.height.toFloat())
        canvas.drawRoundRect(bounds, request.cornerRadiusPx, request.cornerRadiusPx, paint)

        // fade the edges where the card continues, to the color of the card at that edge
        canvas.clipPath(Path().apply { addRoundRect(bounds, request.cornerRadiusPx, request.cornerRadiusPx, Path.Direction.CW) })
        val fade = FADE_HEIGHT_DP * density
        if (cropTop > 0) {
            val color = full[EDGE_SAMPLE_X.coerceAtMost(full.width - 1), cropTop] or OPAQUE
            val top = Paint().apply { shader = LinearGradient(0f, 0f, 0f, fade, color, color and TRANSPARENT_MASK, Shader.TileMode.CLAMP) }
            canvas.drawRect(0f, 0f, bounds.right, fade, top)
        }
        if (cropTop + height < full.height) {
            val color = full[EDGE_SAMPLE_X.coerceAtMost(full.width - 1), cropTop + height - 1] or OPAQUE
            val y = bounds.bottom - fade
            val bottom =
                Paint().apply {
                    shader =
                        LinearGradient(
                            0f,
                            y,
                            0f,
                            bounds.bottom,
                            color and TRANSPARENT_MASK,
                            color,
                            Shader.TileMode.CLAMP,
                        )
                }
            canvas.drawRect(0f, y, bounds.right, bounds.bottom, bottom)
        }
        full.recycle()
        return result
    }

    /** A picture of the card has no keyboard: see [com.ichi2.anki.cardviewer.TypeAnswerWebView] */
    private class NoOpKeyboard {
        @Suppress("unused")
        @JavascriptInterface
        fun setNoSuggest(noSuggest: Boolean) {
            // nothing to configure
        }
    }

    private class NotificationCardWebViewClient(
        private val resourceHandler: ViewerResourceHandler,
        private val pageLoaded: CompletableDeferred<Unit>,
    ) : WebViewClient() {
        override fun shouldInterceptRequest(
            view: WebView?,
            request: WebResourceRequest,
        ): WebResourceResponse? = resourceHandler.shouldInterceptRequest(request)

        // links can't be followed from a picture of the card
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean = true

        override fun onPageFinished(
            view: WebView?,
            url: String?,
        ) {
            pageLoaded.complete(Unit)
        }

        override fun onRenderProcessGone(
            view: WebView?,
            detail: RenderProcessGoneDetail?,
        ): Boolean {
            Timber.w("WebView renderer gone while drawing a card notification")
            pageLoaded.completeExceptionally(IllegalStateException("render process gone"))
            // handled: the WebView is destroyed by renderPage()
            return true
        }
    }

    /**
     * Measurements of the page, in CSS pixels
     *
     * @param answerTop position of `<hr id=answer>`, or `-1`
     */
    @VisibleForTesting
    data class PageMetrics(
        val contentHeight: Float,
        val answerTop: Float,
        val isReady: Boolean,
        val devicePixelRatio: Float,
    ) {
        companion object {
            fun parse(json: String?): PageMetrics? {
                if (json.isNullOrEmpty() || json == "null") return null
                return try {
                    // evaluateJavascript returns a JSON string literal of the JSON object
                    val obj = JSONObject(JSONObject("{\"v\":$json}").getString("v"))
                    PageMetrics(
                        contentHeight = obj.getDouble("height").toFloat(),
                        answerTop = obj.getDouble("answerTop").toFloat(),
                        isReady = obj.getBoolean("ready"),
                        devicePixelRatio = obj.getDouble("dpr").toFloat().takeIf { it > 0 } ?: 1f,
                    )
                } catch (e: JSONException) {
                    Timber.w(e, "invalid page metrics")
                    null
                }
            }
        }
    }

    private suspend fun WebView.evaluate(script: String): String? =
        suspendCancellableCoroutine { continuation ->
            evaluateJavascript(script) { result -> if (continuation.isActive) continuation.resume(result) }
        }

    private suspend fun WebView.measure(): PageMetrics? = PageMetrics.parse(evaluate(METRICS_SCRIPT))

    /** Waits until images, fonts and MathJax are ready, or [READY_TIMEOUT] elapsed */
    private suspend fun WebView.waitUntilReady(): PageMetrics? {
        var metrics: PageMetrics? = null
        withTimeoutOrNull(READY_TIMEOUT) {
            while (true) {
                metrics = measure()
                if (metrics?.isReady == true) break
                delay(POLL_INTERVAL)
            }
        }
        if (metrics?.isReady != true) Timber.d("card not fully ready, drawing it anyway")
        return metrics
    }

    /** Waits for 2 animation frames, so layout changes are painted */
    private suspend fun WebView.waitForFrames() {
        evaluate(
            "window.__ankiNotificationFrames = false;" +
                "requestAnimationFrame(function() { requestAnimationFrame(function() { window.__ankiNotificationFrames = true; }); });",
        )
        withTimeoutOrNull(FRAMES_TIMEOUT) {
            while (evaluate("window.__ankiNotificationFrames === true") != "true") {
                delay(POLL_INTERVAL)
            }
        }
    }

    companion object {
        private val RENDER_TIMEOUT = 7.seconds
        private val READY_TIMEOUT = 3.seconds
        private val FRAMES_TIMEOUT = 600.milliseconds
        private val POLL_INTERVAL = 50.milliseconds
        private val SETTLE_DELAY = 120.milliseconds
        private val RETRY_DELAY = 400.milliseconds

        /** The page is drawn up to this multiple of the maximum height, then cropped */
        private const val MAX_DRAWN_HEIGHT_FACTOR = 4
        private const val FADE_HEIGHT_DP = 20

        /** The edge fades use the color of this column: the margin of the card, usually its background */
        private const val EDGE_SAMPLE_X = 2
        private const val OPAQUE = 0xFF000000.toInt()
        private const val TRANSPARENT_MASK = 0x00FFFFFF
        private const val FOCUS_MARGIN_DP = 12

        /**
         * Height of the content: bottom of `#content`, including its margin.
         * Doesn't use `scrollHeight`, which is at least the height of the viewport.
         */
        private val METRICS_SCRIPT =
            """
            (function() {
                var content = document.getElementById('content') || document.body;
                var rect = content.getBoundingClientRect();
                var marginBottom = parseFloat(getComputedStyle(content).marginBottom) || 0;
                var answer = document.getElementById('answer');
                var card = document.querySelector('.card') || document.body;
                var imagesLoaded = Array.prototype.every.call(document.images, function(i) { return i.complete; });
                var fontsLoaded = !document.fonts || document.fonts.status === 'loaded';
                var mathJaxDone = !card.classList.contains('mathjax-needs-to-render') && card.classList.contains('mathjax-rendered');
                return JSON.stringify({
                    height: rect.bottom + window.scrollY + marginBottom,
                    answerTop: answer ? answer.getBoundingClientRect().top + window.scrollY : -1,
                    ready: imagesLoaded && fontsLoaded && mathJaxDone,
                    dpr: window.devicePixelRatio
                });
            })();
            """.trimIndent()

        private fun View.layoutTo(
            width: Int,
            height: Int,
        ) {
            measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, width, height)
        }

        /** Draws the WebView, scaled by [scale], on a bitmap of [width] x [height] */
        private fun WebView.drawToBitmap(
            width: Int,
            height: Int,
            scale: Float,
            backgroundColor: Int,
        ): Bitmap {
            val bitmap = createBitmap(width, height)
            val canvas = Canvas(bitmap)
            canvas.drawColor(backgroundColor)
            canvas.scale(scale, scale)
            draw(canvas)
            return bitmap
        }

        /**
         * The top of the part of the card to keep, if it is taller than [maxHeight].
         * Keeps [focusTop] (the answer) visible, with a [margin] above it.
         */
        @VisibleForTesting
        fun cropTop(
            contentHeight: Int,
            maxHeight: Int,
            focusTop: Int?,
            margin: Int,
        ): Int {
            if (contentHeight <= maxHeight || focusTop == null) return 0
            return (focusTop - margin).coerceIn(0, contentHeight - maxHeight)
        }

        /** Whether all sampled pixels of [bitmap] have the same color: nothing was drawn */
        @VisibleForTesting
        fun isUniform(bitmap: Bitmap): Boolean {
            val first = bitmap[0, 0]
            val stepX = max(1, bitmap.width / 24)
            val stepY = max(1, bitmap.height / 24)
            for (y in 0 until bitmap.height step stepY) {
                for (x in 0 until bitmap.width step stepX) {
                    if (bitmap[x, y] != first) return false
                }
            }
            return true
        }
    }
}
