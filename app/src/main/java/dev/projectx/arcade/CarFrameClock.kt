package dev.projectx.arcade

import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.SystemClock

/**
 * A projected surface can accept buffers faster than its advertised refresh rate.
 * Limit render requests by elapsed time. LibretroDroid still handles the core's
 * own timing when it doesn't match the display (including 30 Hz projection).
 */
internal class CarFrameClock(refreshRate: Float) {
    private val fps = if (refreshRate in 49f..51f) 50 else 60
    private var start = 0L
    private var tick = 0L

    fun reset(nowMs: Long) {
        start = nowMs
        tick = 0
    }

    fun next(nowMs: Long): Long {
        // Keep the fractional part of a frame. Skip missed ticks after a stall.
        tick = maxOf(tick + 1, (nowMs - start) * fps / 1000 + 1)
        return start + (tick * 1000 + fps - 1) / fps
    }
}

internal class CarFrames(
    private val view: GLSurfaceView,
    refreshRate: Float,
    private val main: Handler,
) : Runnable {
    private val clock = CarFrameClock(refreshRate)

    init {
        view.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

    var running = false
        set(value) {
            if (field == value) return
            field = value
            if (value) {
                clock.reset(SystemClock.uptimeMillis())
                run()
            } else main.removeCallbacks(this)
        }

    override fun run() {
        view.requestRender()
        main.postAtTime(this, clock.next(SystemClock.uptimeMillis()))
    }
}
