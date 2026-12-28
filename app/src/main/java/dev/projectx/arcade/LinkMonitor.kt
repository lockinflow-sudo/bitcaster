package dev.projectx.arcade

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock.elapsedRealtime
import android.view.View
import java.util.Locale
import kotlin.math.*

/** The small monitor alone ticks while the TV is active. */
internal class LinkMonitor(
    context: Context, private val player: Player, var title: String, private val tv: String,
    private val session: Long, val androidAuto: Boolean = false,
    private val wifi: Boolean = false,
    /** Shown with the BitCaster mark while no game is running, in place of the player and the clock. */
    status: String? = null,
) : View(context) {
    var status = status
        set(value) { field = value; invalidate() }
    private val pulse = Path()
    private val painter = Circuit()
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val blips = LongArray(8) { -5000L }
    private var index = 0
    private var second = -1L
    private var stamp = ""
    var running = true
        set(value) { field = value; invalidate() }
    private val tick = Runnable { invalidate() }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    fun input() {
        blips[index] = elapsedRealtime()
        index = (index + 1) % blips.size
        invalidate()
    }

    /** Draw the grid and fixed labels straight into the shell cache. */
    fun paintPanel(painter: Circuit, screen: Box) {
        val unit = min(screen.w / 128f, screen.h / 120f)
        val w = screen.w / unit
        val h = screen.h / unit
        val pc = player.ink.toLong()
        painter.at(screen.x, screen.y, unit) {
            box(0f, 0f, w, h, 0f, shader = fade(0f, h, 0xff0d1530, 0xff091322, 0xff0f0f23))
            for (i in 0..(w / 8).toInt()) line(i * 8f, 0f, i * 8f, h, 0x10a1eeff, .65f)
            for (i in 0..(h / 8).toInt()) line(0f, i * 8f, w, i * 8f, 0x10a1eeff, .65f)
            val link = if (androidAuto) "CAR LINK" else if (wifi) "WI-FI LINK" else "TV LINK"
            label(link, w / 2 - if (wifi) 13 else 10, h * .11f, 7f, pc, true)
            repeat(4) { box(w / 2 + 12 + it * 3.7f, h * .11f + 1 - it * 2, 2f, 3f + it * 2, 0f, pc) }
            if (status == null) label(player.name, w / 2, h * .32f, 26f, pc, true)
            else mark(w / 2, h * .32f, 27f)
            fit(title, w / 2, h * .745f, 7.5f, 5.8f, 0xffeffbff, true, w - 10)
            fit(tv, w / 2, h * .85f, 6f, 5f, 0xffb5c6dc, true, w - 10)
            for (i in 0..(h / 2).toInt()) line(0f, i * 2f, w, i * 2f, 0x2211051c, .4f)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val now = elapsedRealtime()
        val time = (now - session) / 1000
        if (time != second) {
            second = time
            stamp = String.format(Locale.US, "%02d:%02d", time / 60, time % 60)
        }
        val unit = min(width / 128f, height / 120f)
        val w = width / unit
        val h = height / unit
        val pc = player.ink.toLong()
        canvas.scale(unit, unit)
        painter.draw(canvas) {
            pulse.rewind()
            for (i in 0..w.toInt() + 1) {
                val phase = (i + now % 1100 / 25) % 44 - 22
                var y = h * .55 + sin(phase * .55) * exp(-abs(phase) * .25) * 8
                for (whenPressed in blips) {
                    val age = now - whenPressed
                    if (age >= 1100) continue
                    val offset = i - w * (.92f - age / 1050f)
                    if (abs(offset) < 14) y += cos(offset * .71) * (14 - abs(offset)) * 1.2
                }
                val py = y.coerceIn(h * .42, h * .69).toFloat()
                if (i == 0) pulse.moveTo(0f, py) else pulse.lineTo(i.toFloat(), py)
            }
            brush.color = player.ink
            brush.alpha = 65
            brush.strokeWidth = 4f
            canvas.drawPath(pulse, brush)
            brush.alpha = 255
            brush.strokeWidth = 1.45f
            canvas.drawPath(pulse, brush)
            fit(status ?: stamp, w / 2, h * .93f, 7f, 5f, pc, true, w - 18)

        }
        // Input redraws early. Replace the pending tick, or each press would add another one.
        removeCallbacks(tick)
        if (running) {
            val active = now - blips[(index + blips.lastIndex) % blips.size] < 1100
            postDelayed(tick, if (active || status != null) 100L else 1000L)
        }
    }
}
