package app.drivedeck

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A small floating card with Google Maps' next turn: arrow, distance, street and arrival.
 * Over other apps while navigating, when Maps itself is out of sight or only a narrow
 * window. Like a CarPlay alert it only pops up when there's something to do: for a few
 * seconds when a new instruction comes, and from [NEAR_M] before a turn until it's taken
 * (unless set to always show). Drag it anywhere; tap it to open Maps.
 */
class NavCard(
    private val service: HomeGestureService,
    private val displayId: Int,
    private val ctx: Context,
) {
    companion object {
        private const val NEW_STEP_MS = 7000L
        private const val NEAR_M = 400.0
        private val DISTANCE = Regex("""(\d+(?:[.,]\d+)?)\s*(km|m|mi|ft|yd)\b""", RegexOption.IGNORE_CASE)

        /** The distance in a text like "300 m" or "1,2 km", in metres, or null. */
        fun metres(text: String): Double? {
            val m = DISTANCE.find(text) ?: return null
            val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
            return when (m.groupValues[2].lowercase()) {
                "km" -> v * 1000
                "mi" -> v * 1609.34
                "ft" -> v * 0.3048
                "yd" -> v * 0.9144
                else -> v
            }
        }
    }

    private var stepKey: String? = null
    private var showUntil = 0L
    /** The instruction the card was swiped away for: stay away until the next one. */
    private var dismissedKey: String? = null

    private val wm: WindowManager = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private val prefs = Prefs.get(ctx)
    private var shown = false

    private val card = LinearLayout(ctx)
    private val arrow = ImageView(ctx)
    private val title = TextView(ctx)
    private val text = TextView(ctx)
    private val sub = TextView(ctx)

    /** Width of the card: a squarish tile, like CarPlay's turn card. */
    private val cardWidth = dp(236)

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        // Top right corner unless moved.
        val w = ctx.resources.displayMetrics.widthPixels
        x = prefs.getInt(Prefs.KEY_NAVCARD_X + displayId, w - cardWidth - dp(14))
        y = prefs.getInt(Prefs.KEY_NAVCARD_Y + displayId, dp(14))
    }

    init {
        card.orientation = LinearLayout.VERTICAL
        card.background = GradientDrawable().apply {
            setColor(0xF0101012.toInt())
            cornerRadius = dp(22).toFloat()
            // A clear light rim, so the dark card stands out on a dark map at night too.
            setStroke(dp(2), 0x73FFFFFF)
        }
        card.setPadding(dp(16), dp(14), dp(16), dp(14))
        card.elevation = dp(8).toFloat()
        card.minimumWidth = cardWidth

        // Top: big arrow and the distance next to it.
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        arrow.scaleType = ImageView.ScaleType.FIT_CENTER
        // The arrow in an accent colour (Maps draws it in one colour on a clear background).
        arrow.setColorFilter(0xFF5AC8FA.toInt(), android.graphics.PorterDuff.Mode.SRC_IN)
        top.addView(arrow, LinearLayout.LayoutParams(dp(60), dp(60)).apply { marginEnd = dp(12) })
        title.setTextColor(0xFFFFFFFF.toInt())
        title.textSize = 28f
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        title.maxLines = 1
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(top, LinearLayout.LayoutParams(cardWidth - dp(32), ViewGroup.LayoutParams.WRAP_CONTENT))

        // Below: the street / instruction, then arrival.
        text.setTextColor(0xF2FFFFFF.toInt())
        text.textSize = 18f
        text.maxLines = 3
        sub.setTextColor(0xFF8E8E93.toInt())
        sub.textSize = 14f
        sub.maxLines = 2
        listOf(text, sub).forEach {
            it.ellipsize = android.text.TextUtils.TruncateAt.END
            card.addView(it, LinearLayout.LayoutParams(cardWidth - dp(32), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
        }

        // Drag to move, flick sideways to dismiss (until the next instruction), tap to open Maps.
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragging = false
        var downAt = 0L
        card.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; dragging = false
                    downAt = android.os.SystemClock.uptimeMillis()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        params.x = (startX + dx).roundToInt().coerceAtLeast(0)
                        params.y = (startY + dy).roundToInt().coerceAtLeast(0)
                        try { wm.updateViewLayout(card, params) } catch (ex: Exception) {}
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val dx = e.rawX - downX
                    val quick = android.os.SystemClock.uptimeMillis() - downAt < 400
                    if (dragging && quick && abs(dx) > dp(70) && abs(dx) > abs(e.rawY - downY) * 1.5f) {
                        // A flick: put the card back where it was and hide it for this instruction.
                        params.x = startX; params.y = startY
                        dismissedKey = stepKey
                        card.animate().translationX(if (dx > 0) dp(300).toFloat() else -dp(300).toFloat())
                            .alpha(0f).setDuration(160).withEndAction {
                                hide()
                                card.translationX = 0f
                                card.alpha = 1f
                            }.start()
                    } else if (dragging) {
                        prefs.edit().putInt(Prefs.KEY_NAVCARD_X + displayId, params.x)
                            .putInt(Prefs.KEY_NAVCARD_Y + displayId, params.y).apply()
                    } else {
                        v.performClick()
                        Apps.navPackage(ctx)?.let { Apps.launch(service, it) }
                    }
                }
            }
            true
        }
    }

    /** Show the card with the latest guidance, or hide it when [show] is false or there's none. */
    fun update(show: Boolean) {
        val n = MediaListener.nav
        if (!show || n == null) {
            hide()
            if (n == null) stepKey = null
            return
        }
        // Only pop up when there's something to do.
        val now = android.os.SystemClock.elapsedRealtime()
        val distance = metres(n.title) ?: metres(n.text)
        val key = (n.text.ifBlank { n.title.replace(DISTANCE, "") }).trim()
        if (key != stepKey) {
            stepKey = key
            showUntil = now + NEW_STEP_MS
        }
        if (key == dismissedKey) {
            hide()
            return
        }
        val always = prefs.getBoolean(Prefs.KEY_NAVCARD_ALWAYS, false)
        val near = distance != null && distance <= NEAR_M
        if (!always && !near && now >= showUntil) {
            hide()
            return
        }
        title.text = n.title.ifBlank { n.text }
        text.text = if (n.title.isBlank()) "" else n.text
        text.visibility = if (text.text.isNullOrBlank()) View.GONE else View.VISIBLE
        sub.text = n.sub
        sub.visibility = if (n.sub.isBlank()) View.GONE else View.VISIBLE
        val icon = try { n.icon?.loadDrawable(ctx) } catch (e: Exception) { null }
        arrow.setImageDrawable(icon)
        arrow.visibility = if (icon == null) View.GONE else View.VISIBLE
        if (!shown) {
            try {
                wm.addView(card, params)
                shown = true
                card.alpha = 0f
                card.animate().alpha(1f).setDuration(180).start()
            } catch (e: Exception) {
                Diag.log("nav card can't show on display $displayId: ${e.message}")
            }
        }
    }

    fun screenWidth(): Int = ctx.resources.displayMetrics.widthPixels

    fun hide() {
        if (!shown) return
        shown = false
        try { wm.removeView(card) } catch (e: Exception) {}
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
