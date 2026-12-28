package dev.projectx.arcade

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock.uptimeMillis
import android.provider.Settings
import android.view.ViewGroup
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Where the lights run on the dashboard's rim. Places are fractions of the way around it, clockwise from the
 * middle of the top. The right side goes from a to b, and the left side mirrors it. Each pair is a from and a to.
 */
internal enum class RimPattern(val runs: (a: Float, b: Float) -> FloatArray) {
    /** Down both sides, like the library when it opens. */
    FALL({ a, b -> floatArrayOf(a, b, 1 - a, 1 - b) }),
    RISE({ a, b -> floatArrayOf(b, a, 1 - b, 1 - a) }),
    /** From the top around both ways to meet at the bottom. */
    MEET({ _, _ -> floatArrayOf(0f, .5f, 1f, .5f) }),
    /** Two lights follow each other around. */
    CHASE({ _, _ -> floatArrayOf(0f, .5f, .5f, 1f) }),
    /** Down one side and up the other. */
    CROSS({ a, b -> floatArrayOf(a, b, 1 - b, 1 - a) }),
    /** From all four corners to the middle of each side. */
    CLAP({ a, b -> floatArrayOf(a, .25f, b, .25f, 1 - a, .75f, 1 - b, .75f) });

    companion object {
        /**
         * A pattern not used since every one had a turn, and never the last one again. [recent] holds the ones
         * used, newest first.
         */
        fun next(recent: List<Int>, random: Random = Random): RimPattern =
            entries.filter { it.ordinal !in recent }.ifEmpty { entries.filter { it.ordinal != recent.first() } }
                .random(random)

        /** [recent] after [next] is used. It starts again once every pattern has had a turn. */
        fun used(recent: List<Int>, next: RimPattern): List<Int> =
            if (recent.size >= entries.size) listOf(next.ordinal) else listOf(next.ordinal) + recent
    }
}

/** The dashboard before a game: a controller in the player's colour, whose screen says what to do. Only artwork. */
internal class CarWelcome(context: Context) : ViewGroup(context) {
    private val phone = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        ?.takeIf { it.isNotBlank() } ?: Build.MODEL
    private val monitor = LinkMonitor(context, Player.P1, "Choose a game on your phone", phone, 0L,
        androidAuto = true, status = Lobby(context.thisKind).status)
    private val painter = Circuit()
    private var shell: Bitmap? = null
    private var layout: PadLayout? = null
    private var insets = Insets.NONE
    /** Pixels per drawing unit. A dashboard is laid out like a phone on its side, whatever its size and density. */
    private var unit = 1f

    private val rim = PathMeasure()
    private var pattern = RimPattern.FALL
    private var runs = FloatArray(0)
    private var sideStart = 0f
    private var sideEnd = 0f
    private var length = 0f
    private var started = 0L
    private val point = FloatArray(2)
    private val halo = RadialGradient(0f, 0f, 24f, 0x9962ffe0.toInt(), 0x0062ffe0, Shader.TileMode.CLAMP)

    init {
        setWillNotDraw(false)
        contentDescription = "Choose a game on your phone. $phone connected"
        addView(monitor)
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, all ->
            val next = all.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            if (next != insets) { insets = next; shell = null; requestLayout() }
            all
        }
    }

    private var lobby = Lobby(context.thisKind)

    /** The button that lists the games here, with a controller connected, and each player's controller. */
    fun controllers(key: String?, lobby: Lobby) {
        val title = if (key == null) "Choose a game on your phone" else "Press $key to choose a game"
        if (title == monitor.title && lobby == this.lobby) return
        this.lobby = lobby
        monitor.title = title
        monitor.status = lobby.status
        contentDescription = "$title. $phone connected. ${lobby.description}"
        shell = null
        requestLayout()
    }

    /** Starts the lights with another pattern each visit. */
    fun start() {
        val prefs = context.getSharedPreferences("car", Context.MODE_PRIVATE)
        val recent = prefs.getString("rims", null).orEmpty().split(',').mapNotNull { it.toIntOrNull() }
        pattern = RimPattern.next(recent)
        prefs.edit().putString("rims", RimPattern.used(recent, pattern).joinToString(",")).apply()
        runs = pattern.runs(sideStart, sideEnd)
        started = uptimeMillis()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        if (w <= 0 || h <= 0) return
        if (shell == null || w != width || h != height) arrange(w, h)
        val screen = layout?.screen ?: return
        monitor.measure(MeasureSpec.makeMeasureSpec((screen.w * unit).roundToInt(), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec((screen.h * unit).roundToInt(), MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val screen = layout?.screen ?: return
        val x = (screen.x * unit).roundToInt()
        val y = (screen.y * unit).roundToInt()
        monitor.layout(x, y, x + monitor.measuredWidth, y + monitor.measuredHeight)
    }

    private fun arrange(width: Int, height: Int) {
        unit = if (width > height) min(height / 400f, width / 600f) else min(width / 400f, height / 760f)
        val w = width / unit
        val h = height / unit
        val l = carPad(Box(insets.left / unit, insets.top / unit, w - (insets.left + insets.right) / unit,
            h - (insets.top + insets.bottom) / unit), Box(0f, 0f, w, h))
        layout = l
        val ink = Player.P1.ink.toLong()
        shell = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            val canvas = Canvas(it)
            canvas.scale(unit, unit)
            with(Circuit(canvas)) {
                board(w, h, l)
                bezel(l, Player.P1, casting = true, lobby = lobby)
                monitor.paintPanel(this, l.screen)
                for (side in 0..1) path(l.lead(side), ink and 0x66ffffff, 1.6f)
                sockets(l)
                dpad(l.pad, 0, 0, ink)
                val names = PadStyle.PLAYSTATION
                face(l.a, names.faces[1], true, 0f, ink)
                face(l.b, names.faces[2], false, 0f, ink)
                l.x?.let { key -> face(key, names.faces[0], true, 0f, ink) }
                l.y?.let { key -> face(key, names.faces[3], false, 0f, ink) }
                l.shoulders.forEachIndexed { i, key -> lever(key, names.shoulders[i], 0f, ink) }
                lever(l.select, "SELECT", 0f, ink)
                lever(l.start, "START", 0f, ink)
            }
        }
        val edge = 12f
        val round = 24f
        val path = Path().apply {
            moveTo(w / 2, edge)
            lineTo(w - edge - round, edge)
            arcTo(w - edge - 2 * round, edge, w - edge, edge + 2 * round, -90f, 90f, false)
            lineTo(w - edge, h - edge - round)
            arcTo(w - edge - 2 * round, h - edge - 2 * round, w - edge, h - edge, 0f, 90f, false)
            lineTo(edge + round, h - edge)
            arcTo(edge, h - edge - 2 * round, edge + 2 * round, h - edge, 90f, 90f, false)
            lineTo(edge, edge + round)
            arcTo(edge, edge, edge + 2 * round, edge + 2 * round, 180f, 90f, false)
            close()
        }
        rim.setPath(path, false)
        length = rim.length
        val corner = w / 2 - edge - round + round * PI.toFloat() / 4
        sideStart = corner / length
        sideEnd = .5f - sideStart
        runs = pattern.runs(sideStart, sideEnd)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        shell?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        if (started == 0L || runs.isEmpty() || !ValueAnimator.areAnimatorsEnabled()) return
        val time = (uptimeMillis() - started) % EVERY
        var far = 0f
        for (i in runs.indices step 2) far = maxOf(far, abs(runs[i + 1] - runs[i]) * length)
        val lasts = (far * 2.1f).coerceIn(770f, 1500f)
        if (time >= lasts) {
            postInvalidateDelayed(EVERY - time)
            return
        }
        val progress = time / lasts
        // The lights fade in and out, so nothing on the dashboard flashes.
        val shown = minOf(1f, progress * 8, (1 - progress) * 8)
        canvas.save()
        canvas.scale(unit, unit)
        painter.draw(canvas) {
            for (i in runs.indices step 2) spark(runs[i] + (runs[i + 1] - runs[i]) * progress,
                if (runs[i + 1] > runs[i]) 1 else -1, shown)
        }
        canvas.restore()
        postInvalidateOnAnimation()
    }

    private fun Circuit.spark(at: Float, way: Int, shown: Float) {
        place(at * length)
        val headX = point[0]
        val headY = point[1]
        var x = headX
        var y = headY
        for (i in 1..TAIL) {
            place(at * length - way * i * 4f)
            line(x, y, point[0], point[1], ink(shown * (1 - i / (TAIL + 1f))), 2.8f)
            x = point[0]
            y = point[1]
        }
        at(headX, headY) { dot(0f, 0f, 24f, alpha(shown) or 0xffffff, shader = halo) }
        dot(headX, headY, 2.7f, alpha(shown) or 0xeefffa)
    }

    private fun alpha(shown: Float) = (shown * 255).toLong() shl 24
    private fun ink(shown: Float) = alpha(shown) or 0x62ffe0
    private fun place(distance: Float) { rim.getPosTan((distance % length + length) % length, point, null) }

    private companion object {
        const val EVERY = 5000L
        const val TAIL = 9
    }
}

/** Four face keys, four shoulder keys and no sticks, around a screen close to square. */
internal fun carPad(safe: Box, window: Box): PadLayout {
    val l = PadLayout.fit(safe, .93f, Shell.clear(Shell.FALLBACK), window, style = PadStyle.SNES)
    val w = min(72f, (l.pad.w - 8) / 2)
    fun pair(key: Box, inward: Int) = listOf(1, -1).map { Box(key.cx + it * inward * (w / 2 + 4) - w / 2, key.y, w, key.h) }
    val left = pair(l.shoulders[0], 1)
    val right = pair(l.shoulders[1], -1)
    return l.copy(shoulders = listOf(left[0], right[0], left[1], right[1]))
}
