package app.drivedeck

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pages side by side, like CarPlay: swipe left for the next page, right to go back.
 * Page 0 is the dashboard; the pages after it hold all apps. Little dots at the bottom show
 * which page is open.
 *
 * A swipe that starts on [blockView] (the map) is left to that view, so the map still pans.
 */
class HomePager(context: Context) : FrameLayout(context) {

    var page = 0
        private set
    var blockView: (() -> View?)? = null
    /** Sees every touch first (used for dragging apps); returning true takes it. */
    var touchHook: ((MotionEvent) -> Boolean)? = null

    private val density = context.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var offset = 0f
    private var downX = 0f
    private var downY = 0f
    private var startOffset = 0f
    private var dragging = false
    private var blocked = false
    private var velocity: VelocityTracker? = null
    private var anim: ValueAnimator? = null
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setWillNotDraw(false)
    }

    fun addPage(v: View) {
        addView(v, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        place()
    }

    /** Remove every page from [index] on. */
    fun removePagesFrom(index: Int) {
        while (childCount > index) removeViewAt(childCount - 1)
        if (page >= childCount) goTo(childCount - 1, animate = false) else place()
    }

    fun goTo(p: Int, animate: Boolean = true) {
        val target = p.coerceIn(0, max(0, childCount - 1))
        page = target
        val end = target * width.toFloat()
        anim?.cancel()
        if (!animate || width == 0) {
            offset = end
            place()
            return
        }
        anim = ValueAnimator.ofFloat(offset, end).apply {
            duration = 260
            interpolator = DecelerateInterpolator()
            addUpdateListener { offset = it.animatedValue as Float; place() }
            start()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (anim?.isRunning != true) offset = page * width.toFloat()
        place()
    }

    private fun place() {
        for (i in 0 until childCount) getChildAt(i).translationX = i * width - offset
        invalidate()
    }

    // ---------------------------------------------------------------- touch

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (touchHook?.invoke(e) == true) return true
        return super.dispatchTouchEvent(e)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> start(e)
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                detect(e)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!dragging) recycle()
        }
        return dragging
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> start(e)
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                if (!dragging) detect(e)
                if (dragging) {
                    val maxOffset = (childCount - 1) * width.toFloat()
                    val rubber = width * 0.12f
                    offset = (startOffset - (e.x - downX)).coerceIn(-rubber, maxOffset + rubber)
                    place()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    val v = velocity
                    v?.computeCurrentVelocity(1000)
                    val vx = v?.xVelocity ?: 0f
                    val fling = 700 * density
                    val target = when {
                        vx < -fling -> page + 1
                        vx > fling -> page - 1
                        else -> (offset / width).roundToInt()
                    }
                    goTo(target)
                }
                dragging = false
                recycle()
            }
        }
        return true
    }

    private fun start(e: MotionEvent) {
        downX = e.x
        downY = e.y
        startOffset = offset
        dragging = false
        blocked = page == 0 && isOver(blockView?.invoke(), e)
        anim?.cancel()
        recycle()
        velocity = VelocityTracker.obtain().also { it.addMovement(e) }
    }

    private fun detect(e: MotionEvent) {
        if (blocked || dragging || childCount < 2) return
        val dx = e.x - downX
        val dy = e.y - downY
        if (abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f) {
            dragging = true
            downX = e.x
            startOffset = offset
            parent?.requestDisallowInterceptTouchEvent(true)
        }
    }

    private fun isOver(v: View?, e: MotionEvent): Boolean {
        if (v == null || !v.isShown) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return e.rawX >= loc[0] && e.rawX < loc[0] + v.width && e.rawY >= loc[1] && e.rawY < loc[1] + v.height
    }

    private fun recycle() {
        velocity?.recycle()
        velocity = null
    }

    // ---------------------------------------------------------------- page dots

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val n = childCount
        if (n < 2) return
        val r = 3.5f * density
        val gap = 14f * density
        val total = (n - 1) * gap
        val y = height - 9f * density
        val x0 = width / 2f - total / 2f
        val current = (offset / max(1, width)).roundToInt()
        for (i in 0 until n) {
            dot.color = context.getColor(if (i == current) R.color.text else R.color.text2)
            dot.alpha = if (i == current) 230 else 110
            canvas.drawCircle(x0 + i * gap, y, r, dot)
        }
    }
}
