package app.kidsdeck

import android.app.Activity
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import app.decklink.Link
import app.decklink.MirrorStream
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Shows the front screen (DriveDeck's mirror) full screen, without sound. Connects to the
 * TBox, decodes the H.264 stream and draws it, letterboxed to keep its shape. The kids can
 * close it with ✕; it closes by itself when the front stops mirroring.
 */
class MirrorActivity : Activity(), SurfaceHolder.Callback {

    companion object {
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_ID = "id"
        private const val CONNECT_TIMEOUT_MS = 3000
        private const val READ_TIMEOUT_MS = 6000
        private const val MAX_FAILURES = 3

        @Volatile var current: MirrorActivity? = null
            private set
    }

    @Volatile var sessionId = 0L
        private set
    @Volatile private var host = ""
    @Volatile private var port = Link.MIRROR_PORT
    @Volatile private var alive = true
    @Volatile private var surface: Surface? = null
    @Volatile private var socket: Socket? = null
    private var worker: Thread? = null

    private val main = Handler(Looper.getMainLooper())
    private lateinit var video: SurfaceView
    private lateinit var overlay: View
    private lateinit var overlayText: TextView
    private val hideOverlay = Runnable { overlay.animate().alpha(0f).setDuration(250).start() }
    private var videoW = 0
    private var videoH = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_mirror)
        video = findViewById(R.id.video)
        overlay = findViewById(R.id.overlay)
        overlayText = findViewById(R.id.overlayText)
        overlayText.setText(R.string.mirror_showing)
        video.holder.addCallback(this)

        findViewById<View>(R.id.touch).setOnClickListener { showOverlay() }
        findViewById<View>(R.id.btnClose).setOnClickListener {
            LinkService.dismissedMirror = sessionId
            finish()
        }
        findViewById<View>(R.id.root).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitVideo() }

        current = this
        readIntent(intent)
        showOverlay()
        LinkService.announceNow()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val oldId = sessionId
        readIntent(intent)
        // A new session (the front started mirroring again): reconnect.
        if (sessionId != oldId) {
            closeSocket()
            startWorker()
        }
    }

    private fun readIntent(intent: Intent) {
        host = intent.getStringExtra(EXTRA_HOST) ?: host
        port = intent.getIntExtra(EXTRA_PORT, Link.MIRROR_PORT)
        sessionId = intent.getLongExtra(EXTRA_ID, sessionId)
        if (host.isBlank()) finish()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        alive = false
        if (current === this) current = null
        main.removeCallbacksAndMessages(null)
        stopWorker()
        LinkService.announceNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- surface

    override fun surfaceCreated(holder: SurfaceHolder) {
        surface = holder.surface
        startWorker()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surface = null
        stopWorker()
    }

    /** Keep the front's shape: as large as fits, black bars around it. */
    private fun fitVideo() {
        val root = findViewById<View>(R.id.root)
        val rw = root.width
        val rh = root.height
        if (videoW <= 0 || videoH <= 0 || rw <= 0 || rh <= 0) return
        val scale = minOf(rw.toFloat() / videoW, rh.toFloat() / videoH)
        val w = (videoW * scale).toInt()
        val h = (videoH * scale).toInt()
        val lp = video.layoutParams as FrameLayout.LayoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w
            lp.height = h
            lp.gravity = Gravity.CENTER
            video.layoutParams = lp
        }
    }

    // ---------------------------------------------------------------- streaming

    private fun startWorker() {
        if (surface == null || worker?.isAlive == true) return
        worker = Thread({ runStream() }, "kidsdeck-mirror").also { it.start() }
    }

    private fun stopWorker() {
        closeSocket()
        try { worker?.join(800) } catch (e: Exception) {}
        worker = null
    }

    private fun closeSocket() {
        try { socket?.close() } catch (e: Exception) {}
        socket = null
    }

    private fun runStream() {
        var failures = 0
        while (alive && surface != null) {
            val id = sessionId
            val ok = try {
                stream()
            } catch (e: Exception) {
                false
            }
            if (!alive || surface == null) return
            if (id != sessionId) { failures = 0; continue } // a new session came in: go again
            failures = if (ok) 1 else failures + 1
            if (failures >= MAX_FAILURES) {
                main.post {
                    if (alive) {
                        LinkService.mirrorFailedId = sessionId
                        LinkService.mirrorFailedAt = SystemClock.elapsedRealtime()
                        finish()
                    }
                }
                return
            }
            SystemClock.sleep(1000)
        }
    }

    /** One connection: returns true if pictures came through before it ended. */
    private fun stream(): Boolean {
        val out = surface ?: return false
        val s = Socket()
        socket = s
        var gotPicture = false
        var decoder: MediaCodec? = null
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            s.soTimeout = READ_TIMEOUT_MS
            val input = DataInputStream(BufferedInputStream(s.getInputStream(), 256 * 1024))
            val (w, h) = MirrorStream.readHeader(input)
            main.post {
                videoW = w
                videoH = h
                fitVideo()
            }
            val dec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            decoder = dec
            dec.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h), out, null, 0)
            dec.start()
            val info = MediaCodec.BufferInfo()
            while (alive && surface === out) {
                val p = MirrorStream.readPacket(input)
                if (p.type == MirrorStream.PING) {
                    if (drain(dec, info)) gotPicture = true
                    continue
                }
                var fed = false
                while (!fed && alive) {
                    val idx = dec.dequeueInputBuffer(10_000L)
                    if (idx >= 0) {
                        val buf = dec.getInputBuffer(idx)
                        if (buf == null || p.data.size > buf.capacity()) {
                            dec.queueInputBuffer(idx, 0, 0, p.ptsUs, 0)
                        } else {
                            buf.clear()
                            buf.put(p.data)
                            val flags = if (p.type == MirrorStream.CONFIG) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
                            dec.queueInputBuffer(idx, 0, p.data.size, p.ptsUs, flags)
                        }
                        fed = true
                    }
                    if (drain(dec, info)) gotPicture = true
                }
            }
        } finally {
            try { decoder?.stop() } catch (e: Exception) {}
            try { decoder?.release() } catch (e: Exception) {}
            try { s.close() } catch (e: Exception) {}
            if (socket === s) socket = null
        }
        return gotPicture
    }

    /** Shows every decoded picture right away. Returns true if one was shown. */
    @Suppress("DEPRECATION")
    private fun drain(dec: MediaCodec, info: MediaCodec.BufferInfo): Boolean {
        var shown = false
        while (true) {
            val o = dec.dequeueOutputBuffer(info, 0L)
            when {
                o >= 0 -> {
                    dec.releaseOutputBuffer(o, info.size > 0)
                    if (info.size > 0) shown = true
                }
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> continue
                o == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> continue
                else -> return shown
            }
        }
    }

    // ---------------------------------------------------------------- looks

    private fun showOverlay() {
        overlay.animate().alpha(1f).setDuration(180).start()
        main.removeCallbacks(hideOverlay)
        main.postDelayed(hideOverlay, 3500)
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
    }
}
