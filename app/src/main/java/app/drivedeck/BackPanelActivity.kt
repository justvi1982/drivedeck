package app.drivedeck

import android.app.Activity
import android.os.Bundle

/**
 * Shows the back-screen panel over whatever app is open (from the dock's long-press), so
 * that app stays where it is. Closing the panel closes this too.
 */
class BackPanelActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BackPanel(this) { finish() }.show()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
