package app.drivedeck

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * A CarPlay-style dock on the left, over other apps. It stays out of sight, so videos can
 * play full screen. Swipe in from the left edge to bring it; a tap on the app (outside the dock) or a few seconds without touching it
 * slides it away again. Ordinary taps always go to the app.
 *
 * Top to bottom: the time, pinned and recent apps, the "play in the back" button, a
 * split-screen button and a home button.
 *
 * The swipe is caught by a thin strip along the left edge (the middle part of it only).
 */
class AppDock(
    private val service: HomeGestureService,
    private val displayId: Int,
    private val ctx: Context,
) {
    companion object {
        private const val HIDE_AFTER_TAP_MS = 4000L
        private const val SLIDE_MS = 220L
    }

    private val wm: WindowManager = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private val dockWidth = dp(84)
    /** The dock floats a little away from the screen edges, like CarPlay's. */
    private val windowWidth = dockWidth + dp(12)

    /** An app is open on this display and the dock should be around. */
    private var active = false
    /** The dock is on screen right now. */
    private var shown = false
    private var sensorAdded = false
    var lastApp: String? = null

    private val root = FrameLayout(ctx)
    private val panel = LinearLayout(ctx)
    private val clock = TextView(ctx)
    private val date = TextView(ctx)
    private val icons = LinearLayout(ctx)
    private val sensor = View(ctx)

    private val dockParams = params(windowWidth, WindowManager.LayoutParams.MATCH_PARENT).apply {
        gravity = Gravity.TOP or Gravity.START
        // A tap on the app next to the dock slides the dock away (the tap still reaches the app).
        flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    }
    /** The edge strip that catches a swipe in from the left. */
    private val sensorParams = params(dp(30), (ctx.resources.displayMetrics.heightPixels * 0.8f).roundToInt()).apply {
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
    }
    private val hideLater = Runnable { hide() }

    init {
        panel.orientation = LinearLayout.VERTICAL
        panel.gravity = Gravity.CENTER_HORIZONTAL
        // CarPlay look: a floating pill of dark, slightly see-through glass with a faint rim.
        panel.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xD93A3A3C.toInt(), 0xD92C2C2E.toInt(), 0xD9323234.toInt()),
        ).apply {
            cornerRadius = dp(40).toFloat()
            setStroke(dp(1), 0x33FFFFFF)
        }
        panel.elevation = dp(10).toFloat()
        panel.setPadding(0, dp(14), 0, dp(14))
        panel.isClickable = true   // touches on the dock's background stay on the dock

        clock.setTextColor(0xFFFFFFFF.toInt())
        clock.textSize = 17f
        clock.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        clock.gravity = Gravity.CENTER
        clock.textAlignment = View.TEXT_ALIGNMENT_CENTER
        clock.maxLines = 1
        panel.addView(clock, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8); marginEnd = dp(8)
        })
        // During a call the time sits on an orange pill, like CarPlay; tap it for the call screen.
        clock.setOnClickListener {
            if (inCall) { hide(); CallState.open(service, displayId) }
        }

        // The date under the time, smaller and a little dimmer.
        date.setTextColor(0xB3FFFFFF.toInt())
        date.textSize = 11f
        date.gravity = Gravity.CENTER
        date.textAlignment = View.TEXT_ALIGNMENT_CENTER
        date.maxLines = 1
        panel.addView(date, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(1)
        })

        icons.orientation = LinearLayout.VERTICAL
        icons.gravity = Gravity.CENTER
        panel.addView(icons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Play in the back: tap = what YouTube plays at the front (or a link copied just now);
        // hold = the back-screen panel. Messages show in a bubble next to the button, on this
        // screen (a normal toast can land on another of the box's internal screens).
        panel.addView(roundButton(R.drawable.ic_rear, R.string.cd_rear, 0xFF0A84FF.toInt()).apply {
            val button = this
            setOnClickListener {
                bounce(this)
                keepShown()
                BackActions.sendQuick(service) { msg -> bubble(msg, button) }
            }
            setOnLongClickListener {
                hide()
                service.openBackPanel()
                true
            }
        }, LinearLayout.LayoutParams(dp(54), dp(54)).apply { bottomMargin = dp(12) })

        // Split screen: the app in front moves to one half, then pick the second app.
        panel.addView(roundButton(R.drawable.ic_split, R.string.cd_split, 0xFFFFFFFF.toInt()).apply {
            setOnClickListener {
                bounce(this)
                hide()
                service.startSplitScreen(displayId)
            }
        }, LinearLayout.LayoutParams(dp(54), dp(54)).apply { bottomMargin = dp(12) })

        // Home.
        panel.addView(roundButton(R.drawable.ic_apps, R.string.cd_home, 0xFFFFFFFF.toInt()).apply {
            setOnClickListener {
                bounce(this)
                hide()
                service.goHome()
            }
        }, LinearLayout.LayoutParams(dp(58), dp(58)))

        root.addView(panel, FrameLayout.LayoutParams(dockWidth - dp(4), ViewGroup.LayoutParams.MATCH_PARENT).apply {
            marginStart = dp(10); topMargin = dp(12); bottomMargin = dp(12)
        })

        // Swipe in from the left edge: show the dock.
        var edgeDownX = 0f
        var edgeFired = false
        sensor.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { edgeDownX = e.rawX; edgeFired = false }
                MotionEvent.ACTION_MOVE -> if (!edgeFired && active && e.rawX - edgeDownX > dp(18)) {
                    edgeFired = true
                    show(HIDE_AFTER_TAP_MS)
                }
            }
            true
        }
        // A tap on the app while the dock is out: slide it away.
        root.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) hide()
            false
        }
        // Touching the dock itself keeps it open.
        panel.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) keepShown()
            false
        }
    }

    // ---------------------------------------------------------------- state

    /** [on]: an app is open here. [appChanged]: a different app than before came to the front. */
    fun setActive(on: Boolean, appChanged: Boolean) {
        active = on
        if (on) {
            // The dock stays out of sight when an app opens; only a swipe from the edge brings it.
            addSensor()
        } else {
            removeSensor()
            hideNow()
        }
    }

    // ---------------------------------------------------------------- call indicator

    private var inCall = false
    private var callPillShown = false
    private val callPill = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(0xF2FF9F0A.toInt())
            cornerRadius = dp(100).toFloat()
        }
        elevation = dp(6).toFloat()
        setPadding(dp(14), dp(7), dp(14), dp(7))
        addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_phone_handset)
            setColorFilter(0xFFFFFFFF.toInt())
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        contentDescription = ctx.getString(R.string.cd_call)
        setOnClickListener {
            bounce(this)
            CallState.open(service, displayId)
        }
    }
    private val callParams = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
        gravity = Gravity.TOP or Gravity.START
        x = dp(8)
        y = (ctx.resources.displayMetrics.heightPixels * 0.15f).roundToInt()
    }

    /**
     * [on]: a call is going on. [pill]: show the small orange call button over the app here
     * (not when the call screen itself is in front).
     */
    fun setCall(on: Boolean, pill: Boolean) {
        if (on != inCall) {
            inCall = on
            styleClock()
        }
        val want = on && pill && active
        if (want && !callPillShown) {
            try {
                wm.addView(callPill, callParams)
                callPillShown = true
            } catch (e: Exception) {
                Diag.log("call pill failed on display $displayId: ${e.message}")
            }
        } else if (!want && callPillShown) {
            callPillShown = false
            try { wm.removeView(callPill) } catch (e: Exception) {}
        }
    }

    private fun styleClock() {
        if (inCall) {
            clock.background = GradientDrawable().apply {
                setColor(0xFFFF9F0A.toInt())
                cornerRadius = dp(100).toFloat()
            }
            clock.setPadding(0, dp(3), 0, dp(3))
        } else {
            clock.background = null
            clock.setPadding(0, 0, 0, 0)
        }
    }

    fun destroy() {
        setCall(false, false)
        hideBubble.run()
        active = false
        removeSensor()
        hideNow()
        handler.removeCallbacksAndMessages(null)
    }

    private fun show(hideAfter: Long) {
        if (!shown) {
            fill()
            try {
                wm.addView(root, dockParams)
                shown = true
                panel.translationX = -windowWidth.toFloat()
                panel.animate().translationX(0f).setDuration(SLIDE_MS).start()
            } catch (e: Exception) {
                Diag.log("dock can't show on display $displayId: ${e.message}")
                return
            }
        }
        handler.removeCallbacks(hideLater)
        handler.postDelayed(hideLater, hideAfter)
    }

    private fun keepShown() {
        if (!shown) return
        handler.removeCallbacks(hideLater)
        handler.postDelayed(hideLater, HIDE_AFTER_TAP_MS)
    }

    private fun hide() {
        handler.removeCallbacks(hideLater)
        if (!shown) return
        panel.animate().translationX(-windowWidth.toFloat()).setDuration(SLIDE_MS).withEndAction { hideNow() }.start()
    }

    private fun hideNow() {
        handler.removeCallbacks(hideLater)
        if (!shown) return
        shown = false
        try { wm.removeView(root) } catch (e: Exception) {}
    }

    private fun addSensor() {
        if (sensorAdded) return
        try {
            wm.addView(sensor, sensorParams)
            sensorAdded = true
        } catch (e: Exception) {
            Diag.log("dock sensor failed on display $displayId: ${e.message}")
        }
    }

    private fun removeSensor() {
        if (!sensorAdded) return
        sensorAdded = false
        try { wm.removeView(sensor) } catch (e: Exception) {}
    }

    // ---------------------------------------------------------------- message bubble

    private val bubbleView = TextView(ctx).apply {
        setTextColor(0xFFFFFFFF.toInt())
        textSize = 16f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = GradientDrawable().apply {
            setColor(0xF00A84FF.toInt())
            cornerRadius = dp(100).toFloat()
        }
        setPadding(dp(18), dp(12), dp(18), dp(12))
        maxWidth = dp(420)
    }
    private var bubbleShown = false
    private val hideBubble = Runnable {
        if (bubbleShown) {
            bubbleShown = false
            try { wm.removeView(bubbleView) } catch (e: Exception) {}
        }
    }
    private val bubbleParams = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
        gravity = Gravity.TOP or Gravity.START
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE   // never in the way of taps
    }

    /** A short message next to [anchor] (or the dock), on this screen. */
    private fun bubble(msg: String, anchor: View?) {
        handler.post {
            bubbleView.text = msg
            val loc = IntArray(2)
            anchor?.takeIf { it.isAttachedToWindow }?.getLocationOnScreen(loc)
            bubbleParams.x = windowWidth + dp(6)
            bubbleParams.y = if (loc[1] > 0) loc[1] else ctx.resources.displayMetrics.heightPixels / 2
            try {
                if (bubbleShown) wm.updateViewLayout(bubbleView, bubbleParams)
                else { wm.addView(bubbleView, bubbleParams); bubbleShown = true }
            } catch (e: Exception) {
                Diag.log("dock bubble failed: ${e.message}")
            }
            handler.removeCallbacks(hideBubble)
            handler.postDelayed(hideBubble, 3500)
        }
    }

    // ---------------------------------------------------------------- content

    /** The time, then pinned apps and the most recent ones, as many as fit. */
    private fun fill() {
        val pattern = if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm"
        clock.text = SimpleDateFormat(pattern, Locale.getDefault()).format(Date())
        date.text = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date()).replace(".", "")

        icons.removeAllViews()
        val size = dp(52)
        val slot = size + dp(14)
        val height = ctx.resources.displayMetrics.heightPixels
        val fits = ((height - dp(14 + 28 + 66 + 66 + 58 + 14 + 12)) / slot).coerceIn(1, 8)

        val current = service.currentApp(displayId)
        val saved = Prefs.get(ctx).getString(Prefs.KEY_PINS, null)
        val pins = (saved?.split(",")?.filter { it.isNotBlank() } ?: listOfNotNull(Apps.phonePackage(ctx)))
            .filter { Apps.isInstalled(ctx, it) }
        val recent = Apps.recent(ctx, pins.toSet(), fits)
        val list = (pins + recent).distinct().take(fits)
        list.forEach { pkg ->
            val icon = ImageView(ctx).apply {
                setImageDrawable(Apps.iconFor(ctx, pkg, size))
                contentDescription = Apps.label(ctx, pkg)
                // The app in front gets a small light under it, like CarPlay.
                if (pkg == current) {
                    background = GradientDrawable().apply {
                        setColor(0x33FFFFFF)
                        cornerRadius = dp(16).toFloat()
                    }
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                }
                setOnClickListener {
                    bounce(this)
                    Apps.launch(service, pkg)
                    keepShown()
                }
            }
            icons.addView(icon, LinearLayout.LayoutParams(size + dp(6), size + dp(6)).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            })
        }
    }

    private fun roundButton(icon: Int, desc: Int, tint: Int) = ImageView(ctx).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(tint)
        contentDescription = ctx.getString(desc)
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x33FFFFFF, 0x14FFFFFF, 0x24FFFFFF),
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(1), 0x40FFFFFF)
        }
        setPadding(dp(15), dp(15), dp(15), dp(15))
        isClickable = true
    }

    private fun bounce(v: View) {
        v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(70).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
        }.start()
    }

    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    )

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
