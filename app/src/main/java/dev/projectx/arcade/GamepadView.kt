package dev.projectx.arcade

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.SystemClock.elapsedRealtime
import android.view.*
import android.view.KeyEvent.*
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.*

/** The surface stays attached when the window changes shape. Only its bounds change. */
internal class GamepadView(
    context: Context, private val display: View, private var player: Player, private val listener: Listener,
    private val console: Console,
    /** The game is on a TV and this screen shows the link monitor. Lights the cast key. */
    private val casting: Boolean,
    private val feedback: Feedback,
    private val remote: Boolean = false,
    private val openPlayers: (() -> Unit)? = null,
) : ViewGroup(context) {
    interface Listener {
        fun onDpad(x: Int, y: Int)
        fun onStick(x: Float, y: Float, right: Boolean) = Unit
        fun onButton(code: Int, down: Boolean)
        fun onInputComplete() = Unit
        fun onMenu()
        fun onCast()
        /** A control was touched while [locked]. */
        fun onLocked() = Unit
    }

    private var stable = Insets.NONE
    private var density = resources.displayMetrics.density
    private lateinit var geometry: PadLayout
    private var shell: Bitmap? = null
    private val painter = Circuit()
    private var measuredInsets: Insets? = null
    private var corner = Shell.FALLBACK
    private val accent get() = player.ink.toLong()
    private var assigned = !remote

    /** Who's playing, shown beside the logo on the host. */
    var lobby: Lobby? = null
        set(value) {
            if (field == value) return
            field = value
            playerKey?.contentDescription = "Controllers. ${value?.description}"
            requestLayout()
            reskin()
        }
    private val guests get() = lobby?.guests ?: 0

    /** The link monitor on this screen: the display itself on the host, or one a guest shows while the host casts. */
    var monitor: LinkMonitor? = display as? LinkMonitor
        set(value) {
            field = value
            reskin()
        }

    /** A controller plays instead of this screen. Its controls are dimmed and do nothing, but the menu still works. */
    var locked = false
        set(value) {
            if (field == value) return
            release()
            field = value
            update(false)
            invalidate()
        }

    fun showPlayer(value: Player?) {
        assigned = value != null
        player = value ?: Player.P2
        reskin()
    }
    private var boot = elapsedRealtime()
    private val lights = LongArray(2) { -5000L }
    private val traces = Array(2) { PathMeasure() }
    private val point = FloatArray(2)
    /** Bit i of a button mask is codes[i]. Android's X is the RetroPad's north button and Y its west. */
    private val codes = intArrayOf(KEYCODE_BUTTON_A, KEYCODE_BUTTON_B, KEYCODE_BUTTON_SELECT, KEYCODE_BUTTON_START,
        KEYCODE_BUTTON_X, KEYCODE_BUTTON_Y, KEYCODE_BUTTON_L1, KEYCODE_BUTTON_R1, KEYCODE_BUTTON_L2, KEYCODE_BUTTON_R2)
    private val travel = FloatArray(codes.size)
    private val style = console.style
    private var lastDraw = 0L
    private var padId = -1
    private val stickId = intArrayOf(-1, -1)
    private val stickX = FloatArray(2)
    private val stickY = FloatArray(2)
    /** Which of eight directions each stick is pushed in, or -1 near the centre. A new one ticks. */
    private val stickZone = intArrayOf(-1, -1)
    private var touch = ActiveInput.idle
    private var movement = ActiveInput.idle
    private var tiltX = 0
    private var tiltY = 0
    private var dx = 0
    private var dy = 0
    private var held = 0
    private val latch = object : View(context) {
        override fun drawableStateChanged() {
            super.drawableStateChanged()
            this@GamepadView.invalidate()
        }
    }.apply {
        contentDescription = if (remote) "Controller options" else "Pause game"
        isFocusable = true
        setOnClickListener { listener.onMenu() }
    }

    /** Top-right of the bezel header, over the cast symbol. Reaches up past the bezel for an easier tap. */
    private val castArea get() = with(geometry) {
        Box(bezel.right - castWidth, bezel.y - 10, castWidth, screen.y - bezel.y + 10)
    }
    private val playerKey = openPlayers?.let { open ->
        View(context).apply {
            contentDescription = "Controllers"
            setOnClickListener { open() }
        }
    }
    private val castKey = View(context).apply {
        contentDescription = when {
            monitor?.androidAuto == true -> "Playing on Android Auto. Pause game"
            casting -> "Playing on TV. Play on phone"
            else -> "Play on TV"
        }
        setOnClickListener { listener.onCast() }
    }

    init {
        // Let the activity handle physical keys. The surface and latch must not eat controller events.
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        setWillNotDraw(false)
        addView(display)
        addView(latch)
        if (!remote) addView(castKey)
        playerKey?.let { addView(it) }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val next = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.mandatorySystemGestures()
            )
            if (next != stable) { stable = next; requestLayout() }
            insets
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val scale = resources.displayMetrics.density
        val round = screenCorner()
        if (measuredInsets != stable || density != scale || w != width || h != height || round != corner) {
            measuredInsets = stable
            corner = round
            val next = PadLayout.fit(Box(stable.left / scale, stable.top / scale,
                (w - stable.left - stable.right) / scale, (h - stable.top - stable.bottom) / scale),
                console.aspect, Shell.clear(round), Box(0f, 0f, w / scale, h / scale), console.buttonRise, style)
            release()
            density = scale
            geometry = next
            shell = null
            systemGestureExclusionRects = next.controls.map { it.pixels() }
            invalidate()
        }
        fun measureChild(view: View, box: Box) {
            val bounds = box.pixels()
            view.measure(MeasureSpec.makeMeasureSpec(bounds.width(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(bounds.height(), MeasureSpec.EXACTLY))
        }
        measureChild(display, geometry.screen)
        measureChild(latch, geometry.menu)
        measureChild(castKey, castArea)
        playerKey?.let { measureChild(it, geometry.playerArea(guests)) }
    }

    private fun Box.pixels() = Rect((x * density).roundToInt(), (y * density).roundToInt(),
        (right * density).roundToInt(), (bottom * density).roundToInt())

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        geometry.screen.pixels().let { display.layout(it.left, it.top, it.right, it.bottom) }
        geometry.menu.pixels().let { latch.layout(it.left, it.top, it.right, it.bottom) }
        castArea.pixels().let { castKey.layout(it.left, it.top, it.right, it.bottom) }
        playerKey?.let { key ->
            geometry.playerArea(guests).pixels().let { key.layout(it.left, it.top, it.right, it.bottom) }
        }
        glass = glassCorners(geometry.screen.pixels())
    }

    /**
     * The game picture is a rectangle on its own surface. Views drawn after it land on top, so these four
     * bezel-coloured corner pieces round the picture off, like glass set into the shell.
     */
    private var glass = Path()
    private val glassInk = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xff020308.toInt() }
    private fun glassCorners(r: Rect): Path {
        val radius = 9 * density
        val square = Path().apply { addRect(RectF(r), Path.Direction.CW) }
        val rounded = Path().apply { addRoundRect(RectF(r), radius, radius, Path.Direction.CW) }
        return Path().apply { op(square, rounded, Path.Op.DIFFERENCE) }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        canvas.drawPath(glass, glassInk)
    }

    private fun renderShell(): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(density, density)
        val l = geometry
        with(Circuit(canvas)) {
            board(width / density, height / density, l, corner)
            bezel(l, player, casting, remote, assigned, lobby)
            monitor?.paintPanel(this, l.screen)
            for (side in 0..1) {
                val trace = l.lead(side)
                path(trace, accent and 0x66ffffff, 1.6f)
                traces[side].setPath(trace, false)
            }
            sockets(l)
        }
        return bitmap
    }

    fun skipBoot() { boot = -5000L; invalidate() }

    /** Draws the shell again in the current skin. */
    fun reskin() {
        shell = null
        invalidate()
    }

    private fun blip(right: Boolean) {
        lights[if (right) 1 else 0] = elapsedRealtime()
        monitor?.input()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val base = shell ?: renderShell().also { shell = it }
        canvas.drawBitmap(base, 0f, 0f, null)
        val now = elapsedRealtime()
        val step = if (casting) 1f else ((now - lastDraw) / 70f).coerceIn(.1f, .48f)
        lastDraw = now
        val power = if (casting) 1f else (now - boot) / 1000f
        var animate = power < 1
        val l = geometry
        canvas.save()
        canvas.scale(density, density)
        painter.draw(canvas) {
            // A spark runs along the trace from a pressed control.
            if (!casting) for (side in 0..1) {
                val age = (now - lights[side]) / 360f
                if (age >= 1 && power >= 1) continue
                val trace = traces[side]
                trace.getPosTan(trace.length * (if (age < 1) age else 1 - power), point, null)
                glow(point[0], point[1], 27f, accent and 0xb0ffffff)
                dot(point[0], point[1], 3.6f, accent)
                animate = true
            }
            if (power < 1) {
                val lamp = l.bezel
                glow(lamp.x + 20, lamp.y + 14, 12 + 36 * sin(power * PI).toFloat(), accent and 0xaaFFFFFF)
                for (x in listOf(lamp.x, lamp.right)) {
                    glow(x, lamp.bottom - lamp.h * power, 42f, accent and 0x88ffffff)
                }
            }
            for (i in codes.indices) {
                val target = if (held and (1 shl i) == 0) 0f else 1f
                travel[i] += (target - travel[i]).coerceIn(-step, step)
                if (travel[i] != target) animate = true
            }
            if (locked) canvas.saveLayerAlpha(null, 80)
            dpad(l.pad, dx, dy, accent)
            for (i in stickId.indices) {
                val it = (if (i == 0) l.stick else l.rightStick) ?: continue
                val r = it.w / 2
                dot(it.cx, it.cy, r, 0xff10131a)
                dot(it.cx, it.cy, r * .90f, 0xff30343c)
                val x = it.cx + stickX[i] * r * .48f
                val y = it.cy + stickY[i] * r * .48f
                dot(x, y, r * .53f, accent)
                dot(x, y, r * .46f, 0xff181b23)
            }
            face(l.a, style.faces[1], true, travel[0], accent)
            face(l.b, style.faces[2], false, travel[1], accent)
            l.x?.let { face(it, style.faces[0], true, travel[4], accent) }
            l.y?.let { face(it, style.faces[3], false, travel[5], accent) }
            l.shoulders.forEachIndexed { i, key -> lever(key, style.shoulders[i], travel[6 + i], accent) }
            lever(l.select, "SELECT", travel[2], accent)
            lever(l.start, "START", travel[3], accent)
            if (locked) canvas.restore()
            if (l.headerMenu) headerMenu(l, latch.isPressed, accent)
            else lever(l.menu, "", if (latch.isPressed) 1f else 0f, accent)
        }
        canvas.restore()
        if (animate) postInvalidateOnAnimation()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (playerKey != null && ev.x >= playerKey.left && ev.x < playerKey.right &&
            ev.y >= playerKey.top && ev.y < playerKey.bottom) return false
        return !geometry.menu.contains(ev.x / density, ev.y / density)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            release()
            return true
        }
        val index = event.actionIndex
        val id = event.getPointerId(index)
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val x = event.getX(index) / density
            val y = event.getY(index) / density
            if (!locked && padId == -1 && geometry.pad.contains(x, y)) padId = id
            if (!locked && stickId[0] == -1 && geometry.stick?.contains(x, y) == true) { stickId[0] = id; tick(false) }
            if (!locked && stickId[1] == -1 && geometry.rightStick?.contains(x, y) == true) { stickId[1] = id; tick(true) }
            if (geometry.menu.contains(x, y)) { latch.performClick(); return true }
            if (playerKey != null && padId != id && geometry.playerArea(guests).contains(x, y)) {
                playerKey.performClick()
                return true
            }
            if (!remote && padId != id && castArea.contains(x, y)) { castKey.performClick(); return true }
            if (locked && geometry.controls.any { it.contains(x, y) }) listener.onLocked()
        }
        if (locked) return true
        if (action == MotionEvent.ACTION_POINTER_UP && id == padId) padId = -1
        if (action == MotionEvent.ACTION_POINTER_UP) releaseStick(stickId.indexOf(id))
        var xDir = 0
        var yDir = 0
        var buttons = 0
        for (i in 0 until event.pointerCount) {
            if (action == MotionEvent.ACTION_POINTER_UP && i == index) continue
            val x = event.getX(i) / density
            val y = event.getY(i) / density
            val side = stickId.indexOf(event.getPointerId(i))
            if (side >= 0) {
                val stick = (if (side == 0) geometry.stick else geometry.rightStick) ?: continue
                val ax = x - stick.cx
                val ay = y - stick.cy
                val length = hypot(ax, ay)
                val scale = if (length <= stick.w * .05f) 0f else 1 / max(length, stick.w * .45f)
                stickX[side] = ax * scale
                stickY[side] = ay * scale
                listener.onStick(stickX[side], stickY[side], side == 1)
                // Past half way, each of the eight directions clicks like a notch.
                val zone = if (length * scale < .5f) -1
                    else Math.floorMod(Math.round(atan2(ay, ax) / (PI.toFloat() / 4)), 8)
                if (zone != stickZone[side]) {
                    if (zone >= 0) notch(side == 1)
                    stickZone[side] = zone
                }
                invalidate()
            } else if (event.getPointerId(i) == padId) {
                val ax = x - geometry.pad.cx
                val ay = y - geometry.pad.cy
                if (hypot(ax, ay) > geometry.pad.w * .11f) {
                    if (abs(ax) >= abs(ay) * .4142f) xDir = ax.sign.toInt()
                    if (abs(ay) >= abs(ax) * .4142f) yDir = ay.sign.toInt()
                }
            } else {
                buttons = buttons or hit(x, y)
            }
        }
        touch = ActiveInput(xDir, yDir, buttons)
        update(true)
        return true
    }

    private fun hit(x: Float, y: Float): Int = with(geometry) {
        val shoulder = shoulders.indexOfFirst { it.contains(x, y) }
        if (style.diamond && shoulder < 0) diamondHit(x, y).let { if (it != 0) return it }
        when {
            // The bridge between the round keys is the A+B chord.
            !style.diamond && hypot(x - (a.cx + b.cx) / 2, y - (a.cy + b.cy) / 2) < a.w * .19f -> 3
            shoulder >= 0 -> 1 shl (6 + shoulder)
            this.x?.contains(x, y) == true -> 1 shl 4
            this.y?.contains(x, y) == true -> 1 shl 5
            a.contains(x, y) -> 1
            b.contains(x, y) -> 2
            select.contains(x, y) -> 4
            start.contains(x, y) -> 8
            else -> 0
        }
    }

    /** The four face keys are round and packed close. The gap between two neighbours presses both. */
    private fun diamondHit(x: Float, y: Float): Int = with(geometry) {
        val north = this.x ?: return 0
        val west = this.y ?: return 0
        val keys = listOf(north, a, b, west)
        for (i in 0..3) {
            val one = keys[i]
            val two = keys[(i + 1) % 4]
            if (hypot(x - (one.cx + two.cx) / 2, y - (one.cy + two.cy) / 2) < one.w * .22f)
                return FACE_BITS[i] or FACE_BITS[(i + 1) % 4]
        }
        var nearest = -1
        var best = Float.MAX_VALUE
        for (i in 0..3) {
            val distance = hypot(x - keys[i].cx, y - keys[i].cy)
            if (distance < best) { best = distance; nearest = i }
        }
        return if (nearest >= 0 && best < keys[nearest].w * .6f) FACE_BITS[nearest] else 0
    }

    private fun releaseStick(side: Int) {
        if (side < 0 || stickId[side] == -1) return
        stickId[side] = -1
        stickZone[side] = -1
        stickX[side] = 0f
        stickY[side] = 0f
        listener.onStick(0f, 0f, side == 1)
        invalidate()
    }

    fun release() {
        for (side in stickId.indices) releaseStick(side)
        padId = -1
        touch = ActiveInput.idle
        update(false)
    }

    fun tilt(x: Int, y: Int) {
        if (x == tiltX && y == tiltY) return
        tiltX = x
        tiltY = y
        update(false)
    }

    fun active(state: Movement, options: ActiveOptions) {
        active(state.map(options, dx))
    }

    fun active(input: ActiveInput) {
        movement = input
        update(false)
    }

    private fun update(tactile: Boolean) {
        val input = if (locked) ActiveInput.idle else movement.merge(touch, padId != -1, tiltX, tiltY)
        val (x, y, buttons) = input
        if (x == dx && y == dy && buttons == held) return
        if (x != dx || y != dy) {
            dx = x
            dy = y
            listener.onDpad(x, y)
            if (x != 0 || y != 0) {
                if (tactile && padId != -1) tick(false) else blip(false)
            }
        }
        for (i in codes.indices) {
            val mask = 1 shl i
            if ((buttons xor held) and mask != 0) {
                val down = buttons and mask != 0
                listener.onButton(codes[i], down)
                if (down) {
                    // SELECT and the left shoulders light the left trace.
                    val right = i != 2 && i != 6 && i != 8
                    if (tactile) tick(right) else blip(right)
                }
            }
        }
        held = buttons
        listener.onInputComplete()
        invalidate()
    }

    private fun tick(right: Boolean) {
        if (feedback.buttonFeedback) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        blip(right)
    }

    /** A lighter tick for a stick moving into a new direction. */
    private fun notch(right: Boolean) {
        if (feedback.buttonFeedback) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        blip(right)
    }
}

/** Button bits of the face keys north, east, south and west, as in [GamepadView]'s hit test. */
private val FACE_BITS = intArrayOf(1 shl 4, 1, 2, 1 shl 5)
