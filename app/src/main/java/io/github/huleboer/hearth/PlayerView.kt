package io.github.huleboer.hearth

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlin.math.abs

/** YouTube's own embedded player, silent unless asked, and without anything that can take focus. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class PlayerView(
    context: Context,
    private val onPlaying: (Boolean) -> Unit,
    private val onError: (Int) -> Unit,
    private val onEnded: () -> Unit,
    private val onSeek: (position: Int, length: Int) -> Unit,
    private val onGone: () -> Unit,
    private val weak: Boolean,
) : WebView(context) {
    private var current: String? = null
    private var songStart: Long? = null
    private var night = false
    private var lines = 1080
    @Volatile private var volume = 0

    init {
        // With Compose's default of wrap_content, a WebView lays the page out with a height of 0: a black screen.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        isFocusable = false
        isFocusableInTouchMode = false
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        if (BuildConfig.DEBUG) setWebContentsDebuggingEnabled(true)
        setBackgroundColor(Color.BLACK)
        // In the background the video is the first thing to go. It comes back by itself.
        setRendererPriorityPolicy(RENDERER_PRIORITY_IMPORTANT, true)
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        webViewClient = object : WebViewClient() {
            // The page never needs to go anywhere else.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame

            // Android stops the page's process when memory runs out. Without this, the whole app would go with it.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onPlaying(false)
                onGone()
                return true
            }
        }
        // YouTube prefers AV1 whenever the browser says it can play it, also when that is hard work. Then it sends VP9 or H.264 instead.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(this, if (Device.decodesAv1) NO_LINKS else NO_LINKS + NO_AV1, setOf("https://www.youtube.com", "https://www.youtube-nocookie.com"))
        }
        addJavascriptInterface(Bridge(), "hearth")
    }

    /** A tap must open the menu, not pause the video. */
    override fun dispatchTouchEvent(event: MotionEvent) = false

    /** A background loops. A music video follows the song that began at [songStart], in ms, and plays once. With 0 it just plays on.
     * The song is not in the [skips]. */
    fun show(id: String, songStart: Long? = null, skips: List<Part> = emptyList()) {
        require(YouTube.ID.matches(id))
        if (id == current) {
            if (songStart != null && songStart != 0L && this.songStart?.let { abs(it - songStart) > 40 } == true) {
                this.songStart = songStart
                evaluateJavascript("follow($songStart)", null)
            }
            return
        }
        this.songStart = songStart
        val parts = skips.joinToString(",", "[", "]") { "[${it.from},${it.to}]" }
        val first = current == null
        current = id
        if (first) {
            val html = resources.openRawResource(R.raw.player).bufferedReader().readText().replace("VIDEO_ID", id).replace("LOOK", look()).replace("LINES", "$lines").replace("SONG_START", "$songStart").replace("SKIPS", parts)
            // YouTube requires the app id as Referer; without it the player shows "Error 153".
            loadDataWithBaseURL("https://${context.packageName}", html, "text/html", "utf-8", null)
        } else evaluateJavascript("show('$id', $songStart, $parts)", null)
    }

    private fun look() = if (!night) "day" else if (weak) "night light" else "night"

    /** Darker, warmer and less colourful, for late evenings. */
    fun night(on: Boolean) {
        if (on == night) return
        night = on
        if (current != null) evaluateJavascript("document.documentElement.className = '${look()}'", null)
    }

    /** The highest quality to ask for, as 480, 720, 1080 or 2160. Starts at once if a video is on. */
    fun quality(lines: Int) {
        if (lines == this.lines) return
        this.lines = lines
        if (current != null) evaluateJavascript("quality($lines); seek(0)", null)
    }

    /** 0 is silent, 100 is full. */
    fun volume(value: Int) {
        if (value == volume) return
        volume = value
        evaluateJavascript("window.sound && sound()", null)
    }

    /** Without this, the video would be heard while another app is on screen. */
    override fun onPause() {
        away = true
        rest()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        away = false
        rest()
    }

    @Volatile private var away = false
    @Volatile private var covered = false
    private fun rest() = evaluateJavascript("window.rest && rest(${away || covered})", null)

    /** Stops the video while photos cover all of it, to spare the device. */
    fun cover(on: Boolean) {
        if (on == covered) return
        covered = on
        rest()
    }

    fun seek(seconds: Int) = evaluateJavascript("seek($seconds)", null)

    private inner class Bridge {
        @JavascriptInterface fun playing(on: Boolean) { post { onPlaying(on) } }
        @JavascriptInterface fun position(at: Double, length: Double) { post { onSeek(at.toInt(), length.toInt()) } }
        @JavascriptInterface fun volume(): Int = volume
        @JavascriptInterface fun resting(): Boolean = away || covered
        // With the video's ID, since the next one may be on by the time these arrive.
        @JavascriptInterface fun error(code: Int, id: String) { post { if (id == current) onError(code) } }
        @JavascriptInterface fun ended(id: String) { post { if (id == current) onEnded() } }
    }
}

/** The links to other videos that YouTube puts over the end of a video, and when it pauses. */
private const val NO_LINKS = """(function () {
  var style = document.createElement('style');
  style.textContent = '[class*="CreatorEndscreen"],[class^="ytp-ce-"],[class^="ytp-endscreen"],[class^="ytp-cards"],[class^="ytp-pause-overlay"],.ytp-suggestion-set,.ytp-fullscreen-grid{display:none!important}';
  (function add() { var root = document.head || document.documentElement; if (root) root.appendChild(style); else setTimeout(add, 10); })();
})();
"""

private const val NO_AV1 = """(function () {
  var av1 = /av01|av1/i;
  if (window.MediaSource) { var can = MediaSource.isTypeSupported; MediaSource.isTypeSupported = function (type) { return !av1.test(type) && can.call(MediaSource, type); }; }
  var play = HTMLMediaElement.prototype.canPlayType;
  HTMLMediaElement.prototype.canPlayType = function (type) { return av1.test(type) ? '' : play.call(this, type); };
  var info = navigator.mediaCapabilities && navigator.mediaCapabilities.decodingInfo;
  if (info) navigator.mediaCapabilities.decodingInfo = function (what) {
    if (what && what.video && av1.test(what.video.contentType)) return Promise.resolve({ supported: false, smooth: false, powerEfficient: false });
    return info.call(navigator.mediaCapabilities, what);
  };
})();"""
