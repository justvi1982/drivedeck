package app.drivedeck

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.widget.Toast
import app.decklink.Link
import app.decklink.MirrorStream
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/**
 * Mirror: records the TBox screen (with the user's OK, asked by [MirrorStartActivity]),
 * encodes it as H.264 and serves it over TCP on [Link.MIRROR_PORT] to the back screens.
 * No sound: the car plays the front's sound anyway. Netflix and Prime block screen
 * recording, so they show black in the back (use "Open in the back" for those).
 */
class MirrorService : Service() {

    companion object {
        private const val CHANNEL = "mirror"
        private const val NOTIF_ID = 42
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val ACTION_STOP = "app.drivedeck.MIRROR_STOP"
        private const val MAX_SIDE = 1280
        private const val BIT_RATE = 4_000_000
        private const val FPS = 30

        @Volatile var running = false
            private set
        private var instance: MirrorService? = null

        fun start(context: Context, resultCode: Int, data: Intent) {
            val i = Intent(context, MirrorService::class.java)
                .putExtra(EXTRA_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)
            context.startForegroundService(i)
        }

        fun stop(context: Context) {
            val s = instance
            if (s != null) s.shutdown() else RearLink.stopMirror(context)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var server: ServerSocket? = null
    private var drainThread: Thread? = null
    @Volatile private var alive = false
    @Volatile private var config: ByteArray? = null
    private var width = 0
    private var height = 0
    private val viewers = CopyOnWriteArrayList<Viewer>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (alive) shutdown() else stopSelf()
            return START_NOT_STICKY
        }
        // Android wants the foreground notification up before the recording starts.
        goForeground()
        if (alive) {
            // Already mirroring: invite the screens chosen now as well.
            RearLink.startMirror(this)
            return START_NOT_STICKY
        }
        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }
        if (code != Activity.RESULT_OK || data == null || !begin(code, data)) {
            Toast.makeText(this, R.string.mirror_failed, Toast.LENGTH_LONG).show()
            shutdown()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (alive) shutdown()
        if (instance === this) instance = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- start

    private fun begin(code: Int, data: Intent): Boolean {
        try {
            val mpm = getSystemService(MediaProjectionManager::class.java) ?: return false
            val mp = mpm.getMediaProjection(code, data) ?: return false
            projection = mp
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { main.post { if (alive) shutdown() } }
            }, main)

            val dm = DisplayMetrics()
            val dmgr = getSystemService(DisplayManager::class.java)
            @Suppress("DEPRECATION")
            dmgr?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealMetrics(dm)
            val srcW = dm.widthPixels.takeIf { it > 0 } ?: 1280
            val srcH = dm.heightPixels.takeIf { it > 0 } ?: 720
            val scale = min(1f, MAX_SIDE.toFloat() / max(srcW, srcH))
            width = even16(srcW * scale)
            height = even16(srcH * scale)

            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                c.configure(format(full = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (e: Exception) {
                // Some encoders refuse the extra low-latency keys: try the plain set.
                c.reset()
                c.configure(format(full = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            codec = c
            val surf = c.createInputSurface()
            inputSurface = surf
            c.start()

            display = mp.createVirtualDisplay(
                "DriveDeck mirror", width, height, max(dm.densityDpi, 120),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surf, null, null,
            )

            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(Link.MIRROR_PORT))
            server = ss

            alive = true
            running = true
            instance = this
            Thread({ acceptLoop(ss) }, "mirror-accept").start()
            drainThread = Thread({ drainLoop(c) }, "mirror-encode").also { it.start() }
            RearLink.startMirror(this)
            return true
        } catch (e: Exception) {
            return false
        }
    }

    private fun format(full: Boolean): MediaFormat =
        MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            // Keep frames coming while the screen is still, so the back keeps a picture.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 200_000L)
            if (full) {
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LATENCY, 1)
            }
        }

    private fun even16(v: Float): Int = max(16, (v.toInt() / 16) * 16)

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.mirror_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MirrorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_rear)
            .setContentTitle(getString(R.string.mirror_notif_title))
            .setContentText(getString(R.string.mirror_notif_text))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.mirror_notif_stop), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    // ---------------------------------------------------------------- stop

    fun shutdown() {
        val wasAlive = alive
        alive = false
        running = false
        if (instance === this) instance = null
        RearLink.stopMirror(this)
        try { server?.close() } catch (e: Exception) {}
        server = null
        for (v in viewers) v.close()
        viewers.clear()
        try { display?.release() } catch (e: Exception) {}
        display = null
        if (wasAlive) try { codec?.signalEndOfInputStream() } catch (e: Exception) {}
        try { drainThread?.join(600) } catch (e: Exception) {}
        drainThread = null
        try { codec?.stop() } catch (e: Exception) {}
        try { codec?.release() } catch (e: Exception) {}
        codec = null
        try { inputSurface?.release() } catch (e: Exception) {}
        inputSurface = null
        try { projection?.stop() } catch (e: Exception) {}
        projection = null
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {}
        stopSelf()
    }

    // ---------------------------------------------------------------- encoder output

    private fun drainLoop(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        try {
            while (alive) {
                val idx = c.dequeueOutputBuffer(info, 100_000L)
                when {
                    idx >= 0 -> {
                        val buf = c.getOutputBuffer(idx)
                        if (buf != null && info.size > 0) {
                            val bytes = ByteArray(info.size)
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            buf.get(bytes)
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                                onConfig(bytes)
                            } else {
                                val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                                onFrame(key, info.presentationTimeUs, bytes)
                            }
                        }
                        c.releaseOutputBuffer(idx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        // Some encoders only hand the SPS/PPS over here.
                        if (config == null) {
                            val f = c.outputFormat
                            val a = f.getByteBuffer("csd-0")
                            val b = f.getByteBuffer("csd-1")
                            if (a != null) {
                                val first = ByteArray(a.remaining()).also { a.get(it) }
                                val second = if (b != null) ByteArray(b.remaining()).also { b.get(it) } else ByteArray(0)
                                onConfig(first + second)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // Stopped while waiting: fine.
        }
    }

    private fun onConfig(bytes: ByteArray) {
        config = bytes
        val pkt = MirrorStream.packet(MirrorStream.CONFIG, 0L, bytes)
        for (v in viewers) v.queue.offer(pkt)
    }

    private fun onFrame(key: Boolean, ptsUs: Long, bytes: ByteArray) {
        if (viewers.isEmpty()) return
        val pkt = MirrorStream.packet(if (key) MirrorStream.KEY else MirrorStream.FRAME, ptsUs, bytes)
        for (v in viewers) {
            // A new or lagging viewer waits for a key frame, so its picture never breaks up.
            if (v.needKey && !key) continue
            if (v.queue.offer(pkt)) {
                if (key) v.needKey = false
            } else {
                v.queue.clear()
                v.needKey = true
                requestKeyFrame()
            }
        }
    }

    private fun requestKeyFrame() {
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (e: Exception) {
        }
    }

    // ---------------------------------------------------------------- viewers

    private fun acceptLoop(ss: ServerSocket) {
        while (alive) {
            val s = try { ss.accept() } catch (e: Exception) { break }
            try {
                s.tcpNoDelay = true
                val v = Viewer(s)
                viewers.add(v)
                v.start()
                requestKeyFrame()
            } catch (e: Exception) {
                try { s.close() } catch (e2: Exception) {}
            }
        }
    }

    private inner class Viewer(private val socket: Socket) {
        val queue = LinkedBlockingQueue<ByteArray>(90)
        @Volatile var needKey = true
        @Volatile private var open = true

        fun start() {
            Thread({ writeLoop() }, "mirror-viewer").start()
        }

        private fun writeLoop() {
            try {
                val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
                out.write(MirrorStream.header(width, height))
                config?.let { out.write(MirrorStream.packet(MirrorStream.CONFIG, 0L, it)) }
                out.flush()
                val ping = MirrorStream.packet(MirrorStream.PING, 0L, ByteArray(0))
                while (open && alive) {
                    val pkt = queue.poll(1, TimeUnit.SECONDS)
                    out.write(pkt ?: ping)
                    // Send what's waiting in one go, then flush.
                    while (true) out.write(queue.poll() ?: break)
                    out.flush()
                }
            } catch (e: Exception) {
            } finally {
                close()
            }
        }

        fun close() {
            open = false
            viewers.remove(this)
            try { socket.close() } catch (e: Exception) {}
        }
    }
}
