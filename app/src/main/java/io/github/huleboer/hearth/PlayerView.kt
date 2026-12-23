package io.github.huleboer.hearth

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/** YouTube's own embedded player, always muted, looping, and without anything that can take focus. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class PlayerView(
    context: Context,
    private val onPlaying: (Boolean) -> Unit,
    private val onError: (Int) -> Unit,
) : WebView(context) {
    private var current: String? = null

    init {
        // With Compose's default of wrap_content, a WebView lays the page out with a height of 0: a black screen.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        isFocusable = false
        isFocusableInTouchMode = false
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        if (BuildConfig.DEBUG) setWebContentsDebuggingEnabled(true)
        setBackgroundColor(Color.BLACK)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        webViewClient = object : WebViewClient() {
            // The page never needs to go anywhere else.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame
        }
        addJavascriptInterface(Bridge(), "hearth")
    }

    /** A tap must open the menu, not pause the video. */
    override fun dispatchTouchEvent(event: MotionEvent) = false

    fun show(id: String) {
        require(YouTube.ID.matches(id))
        if (id == current) return
        val first = current == null
        current = id
        if (first) {
            val html = resources.openRawResource(R.raw.player).bufferedReader().readText().replace("VIDEO_ID", id)
            // YouTube requires the app id as Referer; without it the player shows "Error 153".
            loadDataWithBaseURL("https://${context.packageName}", html, "text/html", "utf-8", null)
        } else evaluateJavascript("show('$id')", null)
    }

    private inner class Bridge {
        @JavascriptInterface fun playing(on: Boolean) { post { onPlaying(on) } }
        @JavascriptInterface fun error(code: Int) { post { onError(code) } }
    }
}
