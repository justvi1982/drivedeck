package app.drivedeck

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.decklink.Link
import kotlin.math.roundToInt

/**
 * Keeps a YouTube video going in a small window on the home screen.
 *
 * YouTube (without Premium) pauses as soon as you leave it, and won't shrink to a window of
 * its own. So when you come home right after YouTube paused, DriveDeck looks up the same
 * video and plays it on from the same spot here, with the picture in step with the car's
 * sound (the "sound delay"). Tap it for controls: close, bigger, play/pause.
 */
class MiniPlayer(private val activity: Activity, private val root: FrameLayout) {

    companion object {
        private const val ORIGIN = "https://drivedeck.app"
        /** YouTube must have paused at most this long ago for the mini player to pick it up. */
        private const val JUST_PAUSED_MS = 6000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val density = activity.resources.displayMetrics.density
    private var card: FrameLayout? = null
    private var web: WebView? = null
    private var controls: View? = null
    private var playBtn: TextView? = null
    private var videoId: String? = null
    private var positionMs = 0L
    private var playing = false
    /** A video closed with ✕: don't bring it back on the next trip home. */
    private var dismissedTitle: String? = null
    private val hideControls = Runnable { controls?.visibility = View.GONE }

    val isShowing: Boolean get() = card != null

    /** On coming home: if YouTube paused just now, continue it here. */
    fun maybeContinueYouTube() {
        if (!Prefs.get(activity).getBoolean(Prefs.KEY_MINI_PLAYER, false)) return
        if (card != null) return
        val c = RearLink.controllerFor(Link.YOUTUBE) ?: return
        val state = c.playbackState ?: return
        val meta = c.metadata ?: return
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: return
        val justPaused = state.state == PlaybackState.STATE_PAUSED &&
            SystemClock.elapsedRealtime() - state.lastPositionUpdateTime < JUST_PAUSED_MS
        if (!justPaused) return
        if (title == dismissedTitle) return
        val channel = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        val duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val pos = state.position.coerceAtLeast(0L)
        showCard(title)
        Thread({
            val id = YouTubeLookup.find(title, channel, duration)
            handler.post {
                if (card == null) return@post
                if (id == null) {
                    BackActions.toast(activity, activity.getString(R.string.rear_lookup_failed))
                    close()
                } else {
                    play(id, pos)
                }
            }
        }, "mini-lookup").start()
    }

    /** Going to another app: stop, so no sound plays from an invisible window. */
    fun stop() {
        close()
    }

    // ---------------------------------------------------------------- the card

    private fun showCard(title: String) {
        val w = dp(400)
        val h = (w * 9f / 16f).roundToInt()
        val frame = FrameLayout(activity).apply {
            background = GradientDrawable().apply { setColor(Color.BLACK); cornerRadius = dp(18).toFloat() }
            clipToOutline = true
            elevation = dp(10).toFloat()
        }
        val loading = TextView(activity).apply {
            text = title
            setTextColor(0xCCFFFFFF.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), 0)
            maxLines = 3
        }
        frame.addView(loading, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Controls, shown on tap.
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(0x99000000.toInt())
            visibility = View.GONE
        }
        bar.addView(button("✕") {
            dismissedTitle = title
            close()
        })
        playBtn = button("❚❚") { js("toggle()") }
        bar.addView(playBtn)
        bar.addView(button("⤢") { expand() })
        frame.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        controls = bar

        // A see-through layer over the video catches taps to show the controls.
        val tap = View(activity).apply { setOnClickListener { showControls() } }
        frame.addView(tap, 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        root.addView(frame, FrameLayout.LayoutParams(w, h, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(20), dp(20))
        })
        frame.alpha = 0f
        frame.animate().alpha(1f).setDuration(200).start()
        card = frame
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun play(id: String, startMs: Long) {
        val frame = card ?: return
        videoId = id
        positionMs = startMs
        val wv = WebView(activity).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            setBackgroundColor(Color.BLACK)
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
            addJavascriptInterface(Bridge(), "Android")
        }
        val html = activity.assets.open("front_player.html").bufferedReader().use { it.readText() }
            .replace("__VIDEO__", id)
            .replace("__START__", (startMs / 1000L).toString())
            .replace("__DELAY__", RearLink.delayMs.toString())
            .replace("__ORIGIN__", ORIGIN)
        // Under the tap layer and the controls.
        frame.addView(wv, 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        wv.loadDataWithBaseURL("$ORIGIN/", html, "text/html", "utf-8", null)
        web = wv
    }

    private fun expand() {
        val id = videoId ?: return
        val pos = positionMs
        close()
        FrontPlayerActivity.start(activity, id, pos)
    }

    fun close() {
        handler.removeCallbacksAndMessages(null)
        web?.let { w ->
            try { w.evaluateJavascript("pause()", null) } catch (e: Exception) {}
            try { w.destroy() } catch (e: Exception) {}
        }
        web = null
        card?.let { root.removeView(it) }
        card = null
        controls = null
        videoId = null
        playing = false
    }

    private fun showControls() {
        controls?.visibility = View.VISIBLE
        handler.removeCallbacks(hideControls)
        handler.postDelayed(hideControls, 3500)
    }

    private fun button(label: String, onClick: () -> Unit) = TextView(activity).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize = 20f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = GradientDrawable().apply { setColor(0xCC2C2C2E.toInt()); cornerRadius = dp(100).toFloat() }
        layoutParams = LinearLayout.LayoutParams(dp(60), dp(52)).apply { setMargins(dp(8), 0, dp(8), 0) }
        setOnClickListener {
            onClick()
            if (card != null) showControls()
        }
    }

    private fun js(code: String) { web?.evaluateJavascript(code, null) }

    private fun dp(v: Int): Int = (v * density).roundToInt()

    private inner class Bridge {
        @JavascriptInterface
        fun onTick(pos: Long, isPlaying: Boolean) {
            positionMs = pos
            playing = isPlaying
            handler.post { playBtn?.text = if (isPlaying) "❚❚" else "▶" }
        }

        @JavascriptInterface
        fun onState(state: Int) {
            if (state == 0) handler.post { close() }   // ended
        }

        @JavascriptInterface
        fun onError(code: Int) {
            handler.post {
                BackActions.toast(activity, activity.getString(R.string.front_cant_embed))
                close()
            }
        }
    }
}
