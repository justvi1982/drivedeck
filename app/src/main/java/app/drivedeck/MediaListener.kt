package app.drivedeck

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Android only lets an app read other apps' "now playing" sessions if it is an
 * enabled notification listener, so this service mainly holds that permission.
 *
 * It also keeps the latest notification from exactly two apps:
 *  - the small tile's app (Flitsmeister by default), to show its alerts
 *  - the navigation app (e.g. Google Maps), to show the next turn on the map
 * Notifications from every other app are ignored, and nothing is stored on disk.
 */
class MediaListener : NotificationListenerService() {

    data class Alert(
        val title: String,
        val text: String,
        val sub: String,
        val ongoing: Boolean,
        val icon: Icon?,
    )

    companion object {
        @Volatile
        var tile: Alert? = null
            private set

        @Volatile
        var nav: Alert? = null
            private set

        private var instance: MediaListener? = null

        /** Whether Android lets DriveDeck read notifications ("now playing" access is on). */
        val connected: Boolean get() = instance != null

        /** What was last seen of the navigation app's notifications, for the status screen. */
        @Volatile
        var navDebug: String = "nothing seen yet"
            private set
        private val listeners = CopyOnWriteArraySet<() -> Unit>()
        private val main = Handler(Looper.getMainLooper())

        fun addListener(l: () -> Unit) { listeners.add(l) }
        fun removeListener(l: () -> Unit) { listeners.remove(l) }

        /** Call after the tile's or navigation app changes. */
        fun rebuild() {
            val s = instance
            if (s != null) s.rebuildNow() else { tile = null; nav = null; notifyListeners() }
        }

        private fun notifyListeners() { main.post { listeners.forEach { it() } } }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        RearLink.init(this)
        rebuildNow()
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (isWatched(sbn.packageName) || CallState.isWatched(this, sbn)) rebuildNow()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (isWatched(sbn.packageName) || CallState.isWatched(this, sbn)) rebuildNow()
    }

    private fun isWatched(pkg: String): Boolean =
        pkg == Prefs.tileApp(Prefs.get(this)) || pkg == Apps.navPackage(this)

    private fun rebuildNow() {
        val all: List<StatusBarNotification> = try {
            activeNotifications?.toList().orEmpty()
        } catch (e: Exception) {
            emptyList()
        }

        val tilePkg = Prefs.tileApp(Prefs.get(this))
        val mine = all.filter { it.packageName == tilePkg }
        // A real alert beats the app's permanent "running" notification; newest first.
        val tilePick = mine.filter { !it.isOngoing }.maxByOrNull { it.postTime }
            ?: mine.maxByOrNull { it.postTime }
        tile = tilePick?.let { toAlert(it) }

        val navPkg = Apps.navPackage(this)
        val navs = all.filter { it.packageName == navPkg }
        // Turn-by-turn guidance is the app's ongoing "navigation" notification.
        val navPick = navs.filter { it.notification.category == Notification.CATEGORY_NAVIGATION }
            .maxByOrNull { it.postTime }
            ?: navs.filter { it.isOngoing }.maxByOrNull { it.postTime }
        val newNav = navPick?.let { toAlert(it) }
        navDebug = when {
            navPkg == null -> "no navigation app"
            navs.isEmpty() -> "no notification from $navPkg (is navigation on, and are its notifications allowed?)"
            navPick == null -> "${navs.size} notification(s), none for navigation"
            newNav == null -> "navigation notification found, but no text could be read"
            else -> "ok: ${newNav.title} / ${newNav.text}".take(120)
        }
        if ((newNav == null) != (nav == null)) Diag.log(if (newNav == null) "navigation ended" else "navigation: ${newNav.title}")
        nav = newNav
        CallState.update(this, all)

        notifyListeners()
    }

    private fun toAlert(sbn: StatusBarNotification): Alert? {
        val n = sbn.notification
        val ex = n.extras
        var title = ex?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        var text = (ex?.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: ex?.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty().trim()
        var sub = (ex?.getCharSequence(Notification.EXTRA_SUB_TEXT)
            ?: ex?.getCharSequence(Notification.EXTRA_INFO_TEXT))?.toString().orEmpty().trim()
        var icon: Icon? = n.getLargeIcon()
        val isNav = n.category == Notification.CATEGORY_NAVIGATION || sbn.packageName == Apps.navPackage(this)

        // Google Maps often draws its guidance in its own layout, with the plain fields empty.
        // Then read the texts and the turn arrow from that layout itself.
        if (title.isBlank() && text.isBlank() || isNav && icon == null) {
            val (texts, arrow) = readLayout(n)
            if (title.isBlank() && text.isBlank() && texts.isNotEmpty()) {
                title = texts[0]
                text = texts.getOrNull(1).orEmpty()
                if (sub.isBlank()) sub = texts.drop(2).joinToString(" · ")
            }
            if (icon == null && arrow != null) icon = Icon.createWithBitmap(arrow)
        }
        if (isNav && icon == null) icon = n.smallIcon
        if (title.isBlank() && text.isBlank()) return null
        return Alert(title, text, sub, sbn.isOngoing, icon)
    }

    /** The visible texts (in order) and the biggest picture in a notification's own layout. */
    @Suppress("DEPRECATION")
    private fun readLayout(n: Notification): Pair<List<String>, Bitmap?> {
        val views = n.bigContentView ?: n.contentView ?: return Pair(emptyList(), null)
        return try {
            val root = views.apply(this, FrameLayout(this))
            val texts = ArrayList<String>()
            var best: Drawable? = null
            var bestSize = 0
            fun walk(v: View) {
                if (v.visibility != View.VISIBLE) return
                when (v) {
                    is TextView -> v.text?.toString()?.trim()?.takeIf { it.isNotEmpty() && it !in texts }?.let { texts.add(it) }
                    is ImageView -> v.drawable?.let { d ->
                        val size = d.intrinsicWidth * d.intrinsicHeight
                        if (size > bestSize) { best = d; bestSize = size }
                    }
                }
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(root)
            Pair(texts, best?.let { toBitmap(it) })
        } catch (e: Exception) {
            Diag.log("nav layout unreadable: ${e.javaClass.simpleName}")
            Pair(emptyList(), null)
        }
    }

    private fun toBitmap(d: Drawable): Bitmap? {
        if (d is BitmapDrawable) d.bitmap?.let { return it }
        val w = d.intrinsicWidth.takeIf { it > 0 } ?: return null
        val h = d.intrinsicHeight.takeIf { it > 0 } ?: return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, w, h)
        d.draw(Canvas(bmp))
        return bmp
    }
}
