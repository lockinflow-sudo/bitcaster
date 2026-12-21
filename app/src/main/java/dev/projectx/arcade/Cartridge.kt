package dev.projectx.arcade

import android.animation.ValueAnimator
import android.content.Context
import android.os.SystemClock
import android.graphics.*
import android.view.View


internal class Resin(context: Context) : View(context) {
    private var board: Bitmap? = null
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = paint(w, h)

    /** Draws the board again in the current skin. */
    fun redraw() {
        paint(width, height)
        invalidate()
    }

    private fun paint(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val density = resources.displayMetrics.density
        board = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            val canvas = Canvas(it)
            canvas.scale(density, density)
            Circuit(canvas).board(w / density, h / density, corner = screenCorner())
            canvas.drawColor(ti(0x27100c24.toInt()))
        }
    }

    private val circuit = Circuit()
    private var started = 0L
    override fun onDraw(canvas: Canvas) {
        board?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val now = SystemClock.uptimeMillis()
        if (started == 0L) started = now
        val progress = (now - started) / 770f
        if (progress >= 1f) return
        val scale = resources.displayMetrics.density
        val cy = height / scale * progress
        circuit.draw(canvas) {
            at(0f, 0f, scale) {
                for (x in floatArrayOf(12f, width / scale - 12f)) {
                    glow(x, cy, 24f, 0x9962ffe0)
                    box(x - 1.4f, cy - 19, 2.8f, 20f, 1f,
                        shader = fade(cy - 19, 20f, 0x0062ffe0, 0xff62ffe0))
                    dot(x, cy, 2.7f, 0xffeefffa)
                }
            }
        }
        postInvalidateOnAnimation()
    }
}
