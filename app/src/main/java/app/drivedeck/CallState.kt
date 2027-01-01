package app.drivedeck

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.service.notification.StatusBarNotification

/**
 * Whether a phone call is going on, like CarPlay's orange call indicator. Seen two ways: the
 * phone app's ongoing call notification, or Android's audio being in call mode. Tapping the
 * indicator brings the call screen back.
 */
object CallState {

    @Volatile var fromNotification = false
        private set
    @Volatile private var callIntent: PendingIntent? = null
    @Volatile var callPackage: String? = null
        private set

    /** The phone app's call pop-up (a window floating over the apps) is on screen. */
    @Volatile var fromWindow = false
    @Volatile var windowPackage: String? = null

    /** Called by the notification listener with all current notifications. Returns true if it changed. */
    fun update(context: Context, all: List<StatusBarNotification>): Boolean {
        val phonePkg = Apps.phonePackage(context)
        val pick = all.filter { it.notification.category == Notification.CATEGORY_CALL && it.isOngoing }
            .maxByOrNull { it.postTime }
            ?: all.filter { it.packageName == phonePkg && it.isOngoing &&
                it.notification.category != Notification.CATEGORY_SERVICE }.maxByOrNull { it.postTime }
        val now = pick != null
        val changed = now != fromNotification
        fromNotification = now
        callIntent = pick?.notification?.contentIntent
        callPackage = pick?.packageName
        if (changed) Diag.log(if (now) "call seen: ${pick?.packageName}" else "call ended (notification)")
        return changed
    }

    fun isWatched(context: Context, sbn: StatusBarNotification): Boolean =
        sbn.notification.category == Notification.CATEGORY_CALL ||
            sbn.packageName == Apps.phonePackage(context) || sbn.packageName == callPackage

    private fun audioInCall(context: Context): Boolean = try {
        val mode = context.getSystemService(AudioManager::class.java)?.mode
        mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE ||
            (Build.VERSION.SDK_INT >= 33 && mode == AudioManager.MODE_CALL_REDIRECT)
    } catch (e: Exception) {
        false
    }

    fun inCall(context: Context): Boolean = fromNotification || fromWindow || audioInCall(context)

    /** The app that shows the call screen. */
    fun phoneApp(context: Context): String? = callPackage ?: Apps.phonePackage(context) ?: windowPackage

    /** Bring the call screen back, on [displayId] if given. */
    fun open(context: Context, displayId: Int? = null) {
        val opts = if (displayId != null) ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle() else null
        val pi = callIntent
        if (pi != null) {
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    val o = ActivityOptions.makeBasic()
                    if (displayId != null) o.setLaunchDisplayId(displayId)
                    o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    pi.send(context, 0, null, null, null, null, o.toBundle())
                } else {
                    pi.send(context, 0, null, null, null, null, opts)
                }
                return
            } catch (e: Exception) {
            }
        }
        phoneApp(context)?.let { Apps.launch(context, it) }
    }
}
