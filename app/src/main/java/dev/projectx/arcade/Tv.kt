package dev.projectx.arcade

import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import kotlin.math.roundToInt
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import android.provider.Settings
import android.view.Display
import android.widget.FrameLayout

/** A public, switched-on screen that can show an app's own view. */
object Tv {
    fun isTv(display: Display?): Boolean =
        display != null && display.isValid && display.displayId != Display.DEFAULT_DISPLAY &&
            display.state != Display.STATE_OFF &&
            (display.flags and Display.FLAG_PRESENTATION) != 0 &&
            (display.flags and Display.FLAG_PRIVATE) == 0

    /** The connected TV, or null. */
    fun find(context: Context): Display? =
        context.getSystemService(DisplayManager::class.java)?.displays?.firstOrNull(::isTv)

    /** Android's Cast page, where the user picks the TV (a Miracast "Wireless display", such as a Roku). */
    fun openCastSettings(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS))
        } catch (_: Exception) {
            runCatching { context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                .onFailure { context.toast("Open Smart View or Cast in Quick Settings.") }
        }
    }
    /** Android has no public Miracast disconnect API. A successful invocation alone proves nothing. */
    suspend fun stop(activity: ComponentActivity, target: Display) {
        val manager = activity.getSystemService(DisplayManager::class.java)
        fun gone() = !isTv(manager.getDisplay(target.displayId))
        if (gone()) return
        val disconnected = CompletableDeferred<Unit>()
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayRemoved(id: Int) = onDisplayChanged(id)
            override fun onDisplayChanged(id: Int) {
                if (gone()) disconnected.complete(Unit)
            }
        }
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        try {
            runCatching { DisplayManager::class.java.getMethod("disconnectWifiDisplay").invoke(manager) }
            if (!gone()) withTimeoutOrNull(1500) { disconnected.await() }
        } finally {
            manager.unregisterDisplayListener(listener)
        }
        if (!gone() && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            openCastSettings(activity)
            activity.toast("Tap ${target.name}, then Disconnect")
        }
    }
}

/** The TV's own screen: just the game, full screen on black. The phone shows the gamepad. */
class TvScreen(context: Context, display: Display) : Presentation(context, display) {
    private val frame: FrameLayout = FrameLayout(getContext()).apply { setBackgroundColor(Color.BLACK) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 30) window?.setPreferMinimalPostProcessing(true)
        setContentView(frame)
    }

    internal var limit = 1080
        private set

    private var aspect = 1f
    private var picture = TvPicture.ORIGINAL

    internal fun attachGame(view: SurfaceView, height: Int, aspect: Float, picture: TvPicture) {
        this.aspect = aspect
        this.picture = picture
        limit = height
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                val hz = display.refreshRate
                val rate = if (hz in 49f..51f || hz in 99f..101f) 50f else 60f
                if (Build.VERSION.SDK_INT >= 30 && holder.surface.isValid) {
                    runCatching { holder.surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
                }
                if (BuildConfig.DEBUG) Log.d("BitCasterPerf", "TV ${width}x$height at $hz Hz, requested $rate fps")
            }
        })
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> resizeGame(limit) }
        frame.addView(view, FrameLayout.LayoutParams(-1, -1))
        resizeGame(limit)
    }

    internal fun resizeGame(height: Int, picture: TvPicture = this.picture) {
        this.picture = picture
        limit = height
        if (frame.width <= 0 || frame.height <= 0) return
        val (w, h) = tvBuffer(frame.width, frame.height, limit)
        val view = frame.getChildAt(0) as? SurfaceView ?: return
        view.holder.setFixedSize(w, h)
        picture.fit(view, w.toFloat() / h, aspect)
    }
}

// Limit the GL buffer only. The presentation continues to fill the display.
internal fun tvBuffer(width: Int, height: Int, limit: Int): Pair<Int, Int> {
    val scale = minOf(1.0, limit.toDouble() / height, limit * 16.0 / (9 * width))
    return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}

internal enum class TvPicture(val label: String) {
    ORIGINAL("Original"), FULL("Full screen"), ZOOM("Zoom");

    // LibretroDroid centers the game inside its buffer. Scale around the center
    // to remove the bars on one axis, or both axes equally for a cropped zoom.
    fun scale(screen: Float, game: Float): Pair<Float, Float> {
        val x = maxOf(1f, screen / game)
        val y = maxOf(1f, game / screen)
        return when (this) {
            ORIGINAL -> 1f to 1f
            FULL -> x to y
            ZOOM -> maxOf(x, y) to maxOf(x, y)
        }
    }

    fun fit(view: View, screen: Float, game: Float) {
        val (x, y) = scale(screen, game)
        view.scaleX = x
        view.scaleY = y
    }
}

internal fun pspResolution(scale: Int) = "${480 * scale}x${272 * scale}"
