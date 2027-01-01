package app.drivedeck

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * Three see-through "glass" buttons on the map tile: Home, Work and Office. Tap one and the
 * navigation app starts the route straight away. The first tap (or a long press) asks for
 * the address.
 */
class Places(private val activity: Activity, private val mapCard: FrameLayout, private val navPackage: () -> String?) {

    private data class Place(val key: String, val icon: Int, val label: Int)

    private val places = listOf(
        Place("home", R.drawable.ic_place_home, R.string.place_home),
        Place("work", R.drawable.ic_place_work, R.string.place_work),
        Place("office", R.drawable.ic_place_office, R.string.place_office),
    )
    private val prefs = Prefs.get(activity)
    private val density = activity.resources.displayMetrics.density

    fun attach() {
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        places.forEachIndexed { i, p ->
            column.addView(button(p), LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                if (i > 0) marginStart = dp(12)
            })
        }
        mapCard.addView(column, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_HORIZONTAL or Gravity.TOP,
        ).apply { topMargin = dp(14) })

        // Centred at the top of the tile. When the directions card (top left) is showing and
        // would sit under the buttons, they move down just below it.
        val navCard = mapCard.findViewById<View>(R.id.navCard)
        mapCard.viewTreeObserver.addOnGlobalLayoutListener {
            val shift = if (navCard != null && navCard.visibility == View.VISIBLE &&
                navCard.right + dp(8) > column.left) {
                (navCard.bottom + dp(10) - column.top).coerceAtLeast(0).toFloat()
            } else 0f
            if (column.translationY != shift) column.translationY = shift
        }
    }

    /** A round frosted-glass button: light, see-through, a bright rim and a soft shadow. */
    private fun button(p: Place): View = ImageView(activity).apply {
        setImageResource(p.icon)
        contentDescription = activity.getString(p.label)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(15), dp(15), dp(15), dp(15))
        // Daytime: milky glass with a dark icon; at night: smoky glass with a light icon.
        val text = activity.getColor(R.color.text)
        val night = text == 0xFFFFFFFF.toInt()
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (night) intArrayOf(0x4DFFFFFF, 0x1AFFFFFF, 0x33FFFFFF)
            else intArrayOf(0xB3FFFFFF.toInt(), 0x73FFFFFF, 0x99FFFFFF.toInt()),
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(1), if (night) 0x66FFFFFF else 0xE6FFFFFF.toInt())
        }
        setColorFilter(text)
        alpha = 0.96f
        elevation = dp(6).toFloat()
        setOnClickListener {
            it.animate().scaleX(0.88f).scaleY(0.88f).setDuration(80).withEndAction {
                it.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
            val address = prefs.getString(Prefs.KEY_PLACE_PREFIX + p.key, null)
            if (address.isNullOrBlank()) ask(p, thenGo = true) else go(address)
        }
        setOnLongClickListener { ask(p, thenGo = false); true }
    }

    private fun ask(p: Place, thenGo: Boolean) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
            setText(prefs.getString(Prefs.KEY_PLACE_PREFIX + p.key, ""))
            hint = activity.getString(R.string.place_hint)
            setSelection(text.length)
        }
        val box = FrameLayout(activity).apply {
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(input)
        }
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.place_address_title, activity.getString(p.label)))
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                val a = input.text.toString().trim()
                prefs.edit().putString(Prefs.KEY_PLACE_PREFIX + p.key, a).apply()
                if (thenGo && a.isNotBlank()) go(a)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Start the route in the navigation app (Google Maps or Waze), else any map app. */
    private fun go(address: String) {
        val nav = navPackage()
        val q = Uri.encode(address)
        val intent = when (nav) {
            "com.waze" -> Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?q=$q&navigate=yes")).setPackage(nav)
            "com.google.android.apps.maps", null -> Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$q&mode=d"))
                .setPackage("com.google.android.apps.maps")
            else -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q")).setPackage(nav)
        }
        try {
            activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) {
                Toast.makeText(activity, R.string.no_nav, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun dp(v: Int): Int = (v * density).roundToInt()
}
