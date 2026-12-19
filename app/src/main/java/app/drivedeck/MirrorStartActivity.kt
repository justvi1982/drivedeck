package app.drivedeck

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * Invisible step before mirroring: Android shows its own "Start recording?" question
 * (tap "Start now"), then [MirrorService] starts sending the screen to the back.
 */
class MirrorStartActivity : Activity() {

    companion object {
        private const val REQ = 7

        fun launch(context: Context) {
            context.startActivity(
                Intent(context, MirrorStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // already asked
        val mpm = getSystemService(MediaProjectionManager::class.java)
        if (mpm == null) {
            Toast.makeText(this, R.string.mirror_failed, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        // Android 14+: ask for the whole screen straight away, not "one app".
        val ask = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        try {
            startActivityForResult(ask, REQ)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.mirror_failed, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ) {
            if (resultCode == RESULT_OK && data != null) {
                try {
                    MirrorService.start(this, resultCode, data)
                    Toast.makeText(this, R.string.mirror_started, Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, R.string.mirror_failed, Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(this, R.string.mirror_cancelled, Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }
}
