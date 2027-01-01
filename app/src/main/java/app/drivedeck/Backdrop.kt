package app.drivedeck

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Home-screen background in an Audi MMI style: dark graphite that gets a little lighter
 * towards the top left, a soft light reflection, a few thin sweeping lines and a faint red
 * accent. In day mode the same idea in light grey.
 */
class Backdrop(private val night: Boolean, private val density: Float) : Drawable() {

    private val base = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val paths = ArrayList<Pair<Path, Int>>()
    private var accent = Path()

    override fun onBoundsChange(b: android.graphics.Rect) {
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        base.shader = if (night) {
            LinearGradient(0f, 0f, w, h, intArrayOf(0xFF24272B.toInt(), 0xFF121417.toInt(), 0xFF060708.toInt()),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        } else {
            LinearGradient(0f, 0f, w, h, intArrayOf(0xFFF7F8FA.toInt(), 0xFFE9EBEF.toInt(), 0xFFD8DBE0.toInt()),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }
        glow.shader = RadialGradient(w * 0.78f, h * 0.18f, maxOf(w, h) * 0.55f,
            intArrayOf(if (night) 0x1EFFFFFF else 0x66FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)

        // Sweeping lines from the bottom left up to the right, like the lines on the car's dash.
        paths.clear()
        fun sweep(y0: Float, y1: Float, bend: Float, alpha: Int) {
            val p = Path()
            p.moveTo(-w * 0.05f, h * y0)
            p.cubicTo(w * 0.35f, h * (y0 - bend), w * 0.62f, h * (y1 + bend), w * 1.05f, h * y1)
            paths.add(p to alpha)
        }
        sweep(0.92f, 0.38f, 0.10f, 0x30)
        sweep(1.00f, 0.52f, 0.08f, 0x22)
        sweep(1.10f, 0.66f, 0.06f, 0x18)
        accent = Path().apply {
            moveTo(-w * 0.05f, h * 0.97f)
            cubicTo(w * 0.35f, h * 0.88f, w * 0.62f, h * 0.53f, w * 1.05f, h * 0.45f)
        }
        line.shader = LinearGradient(0f, 0f, w, 0f,
            intArrayOf(Color.TRANSPARENT, if (night) Color.WHITE else Color.BLACK, Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.drawRect(b, base)
        canvas.drawRect(b, glow)
        line.strokeWidth = 1.2f * density
        for ((p, a) in paths) {
            line.alpha = if (night) a else a / 2
            canvas.drawPath(p, line)
        }
        // A thin red accent, barely there.
        val red = Paint(line).apply {
            shader = LinearGradient(0f, 0f, b.width().toFloat(), 0f,
                intArrayOf(0x00E3001B, if (night) 0x80E3001B.toInt() else 0x59E3001B, 0x00E3001B),
                floatArrayOf(0.1f, 0.6f, 1f), Shader.TileMode.CLAMP)
            alpha = 255
            strokeWidth = 1.6f * density
        }
        canvas.drawPath(accent, red)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
