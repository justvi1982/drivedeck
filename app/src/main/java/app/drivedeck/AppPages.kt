package app.drivedeck

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The app pages after the dashboard: all apps, 2 rows of 5 per page, in your own order.
 *
 * Like an iPhone: hold an app until everything wiggles, then drag it to another spot. Hold
 * it against the left or right edge to move it to another page. The small round badge on
 * each app pins it to the rail (or unpins it). "Done", Home, or leaving the pages ends it.
 */
class AppPages(
    private val act: Activity,
    private val pager: HomePager,
    private val root: FrameLayout,
    private val isPinned: (String) -> Boolean,
    private val togglePin: (String) -> Unit,
    private val launch: (String, View) -> Unit,
) {
    companion object {
        private const val PER_ROW = 5
        private const val ROWS = 2
        private const val PER_PAGE = PER_ROW * ROWS
        private const val EDGE_HOLD_MS = 650L
    }

    private class Cell(val view: View, val badge: View?, val pkg: String, val page: Int)

    private val prefs = Prefs.get(act)
    private val density = act.resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(act).scaledTouchSlop

    private var apps: List<AppEntry> = emptyList()
    private var order: MutableList<String> = mutableListOf()
    private val cells = ArrayList<Cell>()
    private val wiggles = ArrayList<ValueAnimator>()

    var editing = false
        private set
    private var doneBtn: View? = null

    // Dragging
    private var candidate: String? = null
    private var fromLongPress = false
    private var downX = 0f
    private var downY = 0f
    private var dragging: String? = null
    private var dragView: ImageView? = null
    private var hoverPkg: String? = null
    private var edgeDir = 0
    private val edgeFlip = object : Runnable {
        override fun run() {
            val d = dragging ?: return
            val target = pager.page + edgeDir
            if (edgeDir == 0 || target < 1 || target >= pager.childCount) return
            // Move the app to the near end of the next (or previous) page.
            val from = order.indexOf(d)
            order.removeAt(from)
            val to = if (edgeDir > 0) ((target - 1) * PER_PAGE).coerceAtMost(order.size)
            else (target * PER_PAGE - 1).coerceIn(0, order.size)
            order.add(to, d)
            pager.goTo(target)
            build()
            handler.postDelayed(this, EDGE_HOLD_MS + 250)
        }
    }

    init {
        pager.touchHook = { e -> onTouch(e) }
    }

    fun setApps(list: List<AppEntry>) {
        apps = list
        order = ordered(list).toMutableList()
        build()
    }

    /** Saved order first; apps not in it (new ones) after, alphabetically. */
    private fun ordered(list: List<AppEntry>): List<String> {
        val known = list.map { it.packageName }
        val saved = prefs.getString(Prefs.KEY_APP_ORDER, null)?.split(",")?.filter { it in known }.orEmpty()
        var order = saved + known.filter { it !in saved }
        if (!prefs.getBoolean(Prefs.KEY_FIRST_PAGE_SET, false)) {
            // One time: put the chosen ten on the first page, in this order; the rest follow.
            val first = firstPage(list)
            order = first + order.filter { it !in first }
            prefs.edit()
                .putString(Prefs.KEY_APP_ORDER, order.joinToString(","))
                .putBoolean(Prefs.KEY_FIRST_PAGE_SET, true)
                .apply()
        }
        return order
    }

    /** Ziggo GO, Spotify, YouTube, Claude, Netflix, phone, Flitsmeister, Maps, Settings, Play Store. */
    private fun firstPage(list: List<AppEntry>): List<String> {
        fun find(pkgs: List<String>, labels: List<String>): String? =
            list.firstOrNull { it.packageName in pkgs }?.packageName
                ?: list.firstOrNull { a -> labels.any { a.label.trim().equals(it, ignoreCase = true) } }?.packageName
                ?: list.firstOrNull { a -> labels.any { a.label.contains(it, ignoreCase = true) } }?.packageName
        val picks = listOf(
            find(listOf("com.lgi.ziggotv", "com.lgi.orionandroid"), listOf("Ziggo GO", "Ziggo")),
            find(listOf("com.spotify.music"), listOf("Spotify")),
            find(listOf("com.google.android.youtube"), listOf("YouTube")),
            find(listOf("com.anthropic.claude"), listOf("Claude")),
            find(listOf("com.netflix.mediaclient"), listOf("Netflix")),
            Apps.phonePackage(act)?.takeIf { p -> list.any { it.packageName == p } }
                ?: find(emptyList(), listOf("Phone", "Telefoon", "Bluetooth")),
            find(listOf("nl.flitsmeister"), listOf("Flitsmeister")),
            find(listOf("com.google.android.apps.maps"), listOf("Maps")),
            find(listOf("com.android.settings"), listOf("Settings", "Instellingen")),
            find(listOf("com.android.vending"), listOf("Play Store")),
        )
        return picks.filterNotNull().distinct()
    }

    private fun save() {
        prefs.edit().putString(Prefs.KEY_APP_ORDER, order.joinToString(",")).apply()
    }

    // ---------------------------------------------------------------- layout

    private fun build() {
        val keepPage = pager.page
        wiggles.forEach { it.cancel() }
        wiggles.clear()
        cells.clear()
        pager.removePagesFrom(1)
        val byPkg = apps.associateBy { it.packageName }
        order.chunked(PER_PAGE).forEachIndexed { i, chunk ->
            val pageIndex = i + 1
            val page = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(14), dp(8), dp(22))
            }
            chunk.chunked(PER_ROW).forEach { rowPkgs ->
                val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                rowPkgs.forEach { pkg ->
                    val app = byPkg[pkg] ?: return@forEach
                    row.addView(cell(app, pageIndex), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                }
                repeat(PER_ROW - row.childCount) { row.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f)) }
                page.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
            repeat(ROWS - page.childCount) {
                page.addView(View(act), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
            pager.addPage(page)
        }
        if (keepPage != pager.page) pager.goTo(keepPage, animate = false)
    }

    private fun cell(app: AppEntry, pageIndex: Int): View {
        val size = dp(76)
        val holder = FrameLayout(act)
        val column = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        column.addView(ImageView(act).apply { setImageDrawable(Apps.iconFor(act, app.packageName, size)) },
            LinearLayout.LayoutParams(size, size))
        column.addView(TextView(act).apply {
            text = app.label
            setTextColor(act.getColor(R.color.text))
            textSize = 15f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        holder.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        var badge: View? = null
        if (editing) {
            // Pin badge: ✓ pinned to the rail, + not.
            val pinned = isPinned(app.packageName)
            badge = TextView(act).apply {
                text = if (pinned) "✓" else "+"
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (pinned) act.getColor(R.color.accent) else 0xCC48484A.toInt())
                }
            }
            holder.addView(badge, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER).apply {
                leftMargin = -size / 2 - dp(4)
                topMargin = -size / 2 - dp(16)
            })
            if (app.packageName == dragging) holder.alpha = 0.2f
            wiggles.add(ObjectAnimator.ofFloat(holder, "rotation", -1.6f, 1.6f).apply {
                duration = 120L + (app.packageName.hashCode() and 31)
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            })
        } else {
            holder.isClickable = true
            holder.setOnClickListener { launch(app.packageName, it) }
            holder.setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                enterEdit(app.packageName)
                true
            }
        }
        cells.add(Cell(holder, badge, app.packageName, pageIndex))
        return holder
    }

    // ---------------------------------------------------------------- edit mode

    /** Start wiggling; [startPkg] follows the finger that's still down on it. */
    fun enterEdit(startPkg: String?) {
        if (!editing) {
            editing = true
            showDone()
        }
        candidate = startPkg
        fromLongPress = startPkg != null
        build()
    }

    fun exitEdit() {
        if (!editing) return
        endDrag()
        editing = false
        candidate = null
        save()
        hideDone()
        build()
    }

    private fun showDone() {
        if (doneBtn != null) return
        val b = TextView(act).apply {
            setText(R.string.done)
            setTextColor(Color.WHITE)
            textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(dp(22), 0, dp(22), 0)
            background = GradientDrawable().apply { setColor(act.getColor(R.color.accent)); cornerRadius = dp(100).toFloat() }
            elevation = dp(6).toFloat()
            setOnClickListener { exitEdit() }
        }
        root.addView(b, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48), Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(14), dp(18), 0)
        })
        doneBtn = b
    }

    private fun hideDone() {
        doneBtn?.let { root.removeView(it) }
        doneBtn = null
    }

    // ---------------------------------------------------------------- touch (edit mode)

    /** Gets every touch on the pages first. True = handled here (not paging, not the cell). */
    private fun onTouch(e: MotionEvent): Boolean {
        if (!editing) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fromLongPress = false
                val c = cellAt(e.rawX, e.rawY)
                candidate = c?.pkg
                downX = e.rawX
                downY = e.rawY
                return c != null
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging == null) {
                    val cand = candidate ?: return false
                    if (!fromLongPress && hypot(e.rawX - downX, e.rawY - downY) < slop) return true
                    startDrag(cand, e)
                }
                moveDrag(e)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging != null) {
                    endDrag()
                    return true
                }
                val cand = candidate
                candidate = null
                fromLongPress = false
                if (cand != null) {
                    // A tap on the badge pins or unpins.
                    val c = cells.firstOrNull { it.pkg == cand }
                    if (e.actionMasked == MotionEvent.ACTION_UP && c?.badge != null && isOver(c.badge, e.rawX, e.rawY, dp(10))) {
                        togglePin(cand)
                        build()
                    }
                    return true
                }
                return false
            }
        }
        return false
    }

    private fun startDrag(pkg: String, e: MotionEvent) {
        dragging = pkg
        candidate = null
        val size = dp(86)
        val v = ImageView(act).apply {
            setImageDrawable(Apps.iconFor(act, pkg, size))
            elevation = dp(12).toFloat()
            scaleX = 1.1f
            scaleY = 1.1f
        }
        root.addView(v, FrameLayout.LayoutParams(size, size))
        dragView = v
        placeDragView(e)
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        build()
    }

    private fun moveDrag(e: MotionEvent) {
        val d = dragging ?: return
        placeDragView(e)
        // Over another app: take its place.
        val c = cellAt(e.rawX, e.rawY)
        if (c != null && c.pkg != d && c.pkg != hoverPkg) {
            hoverPkg = c.pkg
            val to = order.indexOf(c.pkg)
            order.remove(d)
            order.add(to.coerceIn(0, order.size), d)
            build()
        } else if (c == null) {
            hoverPkg = null
        }
        // Held against an edge: go to the next or previous page.
        val loc = IntArray(2)
        pager.getLocationOnScreen(loc)
        val dir = when {
            e.rawX < loc[0] + dp(44) -> -1
            e.rawX > loc[0] + pager.width - dp(44) -> 1
            else -> 0
        }
        if (dir != edgeDir) {
            edgeDir = dir
            handler.removeCallbacks(edgeFlip)
            if (dir != 0) handler.postDelayed(edgeFlip, EDGE_HOLD_MS)
        }
    }

    private fun endDrag() {
        handler.removeCallbacks(edgeFlip)
        edgeDir = 0
        dragView?.let { root.removeView(it) }
        dragView = null
        if (dragging != null) {
            dragging = null
            hoverPkg = null
            save()
            build()
        }
    }

    private fun placeDragView(e: MotionEvent) {
        val v = dragView ?: return
        val loc = IntArray(2)
        root.getLocationOnScreen(loc)
        val size = v.layoutParams.width
        v.translationX = e.rawX - loc[0] - size / 2f
        v.translationY = e.rawY - loc[1] - size / 2f
    }

    private fun cellAt(x: Float, y: Float): Cell? =
        cells.firstOrNull { it.page == pager.page && isOver(it.view, x, y, 0) }

    private fun isOver(v: View, x: Float, y: Float, extra: Int): Boolean {
        if (!v.isShown) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return x >= loc[0] - extra && x < loc[0] + v.width + extra && y >= loc[1] - extra && y < loc[1] + v.height + extra
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
