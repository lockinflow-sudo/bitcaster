package dev.projectx.arcade

import android.content.Context
import android.graphics.Canvas
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.abs

/** Three accessible targets. Swipes, taps and left/right controller keys use the same ring. */
internal class SystemCarousel(context: Context,
    private val systems: List<Console?> = listOf(null) + Console.entries.filter { it.available },
    private val select: (Console?) -> Unit) : LinearLayout(context) {
    private var index = 0
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var down = 0f
    private val cards = (-1..1).map { step ->
        SystemCard(context, step == 0).apply {
            addView(this, LayoutParams(0, LayoutParams.MATCH_PARENT, if (step == 0) 1.5f else 1f))
            if (step != 0) tap { shift(step) }
            else isFocusable = true
        }
    }

    init {
        background = context.round(ti(0xff0c0c1b.toInt()), 12, ti(0xff49455f.toInt()))
        clipToOutline = true
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, context.dp(15))
        bind(null)
    }

    fun bind(console: Console?) {
        index = systems.indexOf(console)
        cards.forEachIndexed { position, card ->
            card.system = systems[(index + position - 1 + systems.size) % systems.size]
            card.contentDescription = card.system?.label ?: "All systems"
            card.isSelected = position == 1
            card.invalidate()
        }
        invalidate()
    }

    fun shift(step: Int) {
        bind(systems[(index + step + systems.size) % systems.size])
        cards.forEach {
            it.translationX = step * width * .22f
            it.alpha = .45f
            it.animate().translationX(0f).alpha(1f).setDuration(190).start()
        }
        select(systems[index])
        cards[1].sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SELECTED)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) shift(step)
        return true
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) down = event.x
        return event.actionMasked == MotionEvent.ACTION_MOVE && abs(event.x - down) > slop
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val distance = event.x - down
            when {
                abs(distance) > maxOf(slop * 2, width / 12) -> shift(if (distance < 0) 1 else -1)
                abs(distance) <= slop -> performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private val brush = Circuit()
    override fun dispatchDraw(canvas: Canvas) {
        brush.draw(canvas) {
            at(width / 2f, height / 2f, resources.displayMetrics.density) {
                glow(0f, 0f, 105f, t(0x384c7298))
                val y = height / resources.displayMetrics.density / 2 - 10f
                for (i in systems.indices) {
                    val x = (i - (systems.size - 1) / 2f) * 16
                    if (index == i) box(x - 6, y - 2, 12f, 4f, 2f, mint.toLong())
                    else dot(x, y, 2f, 0xff787597)
                }
            }
        }
        super.dispatchDraw(canvas)
    }
}

private class SystemCard(context: Context, val center: Boolean) : Instrument(context) {
    var system: Console? = null

    override fun Circuit.paint(w: Float, h: Float) {
        // Grows past its phone size only on screens with room for a taller carousel.
        val grow = (h / 141).coerceIn(1f, 1.6f)
        val size = (if (center) 19f else 12f) * grow
        val scale = minOf((w - 6) / 120, (h - size - 10) / 80, (if (center) 1.2f else .68f) * grow)
        val cy = h / 2 - size * .55f
        at(w / 2, cy, scale) {
            when (system) {
                Console.NES -> nes()
                Console.GAME_BOY -> handheld()
                Console.PSP -> widescreen()
                Console.SNES -> roundPad()
                Console.PLAYSTATION, Console.PS2 -> gripPad()
                Console.GBA -> wideHandheld()
                null -> {
                    at(10f, -7f, .8f) { c.rotate(10f); nes() }
                    at(-9f, 6f, .75f) { c.rotate(-12f); handheld() }
                }
            }
        }
        label(system?.label ?: "All systems", w / 2, cy + 40 * scale + size * .55f,
            size, if (center) 0xffffffff else 0xffc4c1d6, limit = w - 2)
        if (!center) box(0f, 0f, w, h, 0f, 0x510c0c1b)
    }

    private fun Circuit.cross(x: Float, y: Float, s: Float) = at(x, y, s) {
        box(-13f, -4f, 26f, 8f, 1f, 0xff121222)
        box(-4f, -13f, 8f, 26f, 1f, 0xff121222)
        dot(0f, 0f, 2.5f, 0xff424050)
    }

    private fun Circuit.widescreen() {
        box(-57f, -25f, 114f, 53f, 21f, 0xffaaa7bc)
        box(-57f, -26f, 114f, 51f, 20f, 0xff47445d)
        box(-54f, -23f, 108f, 46f, 17f, 0xff26243b)
        box(-32f, -19f, 64f, 38f, 3f, 0xff0c0c1b)
        box(-29f, -16f, 58f, 32f, 1f, 0xff70c9bd)
        cross(-43f, -5f, .62f)
        dot(-43f, 10f, 4f, 0xff9794ae)
        dot(43f, -9f, 3f, 0xff3fd6b4)
        dot(50f, -2f, 3f, 0xffff526b)
        dot(43f, 5f, 3f, 0xff80aaff)
        dot(36f, -2f, 3f, 0xfff891c5)
    }

    private fun Circuit.nes() {
        box(-56f, -24f, 112f, 54f, 5f, 0xff79768b)
        box(-56f, -27f, 112f, 54f, 5f, 0xffe5e3ec)
        box(-52f, -18f, 104f, 41f, 2f, 0xff2d293e)
        cross(-34f, 3f, 1f)
        repeat(2) {
            box(-16f, -15f + it * 6, 31f, 4f, 2f, 0xff83808b)
            box(-16f, 11f + it * 6, 31f, 4f, 2f, 0xff83808b)
            dot(26f + it * 17, 7f, 7f, 0xffff526b)
        }
        box(-16f, -3f, 31f, 11f, 2f, 0xffdad8e3)
        repeat(2) { box(-11f + it * 13, 1f, 8f, 3f, 1f, 0xff242331) }
        box(20f, -13f, 28f, 3f, 1f, 0xffff526b)
    }

    /** A rounded gamepad with four face buttons in a diamond and shoulder keys along the top. */
    private fun Circuit.roundPad() {
        box(-46f, -25f, 18f, 8f, 3f, 0xff6c6880)
        box(28f, -25f, 18f, 8f, 3f, 0xff6c6880)
        box(-54f, -18f, 108f, 46f, 23f, 0xff79768b)
        box(-54f, -21f, 108f, 46f, 23f, 0xffd8d6e2)
        cross(-30f, 2f, .78f)
        box(-10f, 4f, 8f, 3f, 1.5f, 0xff6c6880)
        box(3f, 4f, 8f, 3f, 1.5f, 0xff6c6880)
        val colors = longArrayOf(0xff8f7bff, 0xffff526b, 0xffffd857, 0xff3fd6b4)
        for ((i, p) in listOf(0f to -11f, 10f to -1f, 0f to 9f, -10f to -1f).withIndex()) {
            dot(30f + p.first, 1f + p.second, 5.2f, colors[i])
        }
    }

    /** A gamepad with two grips, four face buttons and two pairs of shoulder keys. */
    private fun Circuit.gripPad() {
        for (side in intArrayOf(-1, 1)) at(0f, 0f) {
            c.scale(side.toFloat(), 1f)
            box(24f, -27f, 22f, 6f, 3f, 0xff56536a)
            box(24f, -22f, 22f, 6f, 3f, 0xff6c6880)
            box(22f, -4f, 28f, 40f, 14f, 0xff79768b)
            box(22f, -7f, 28f, 40f, 14f, 0xffc9c7d4)
        }
        box(-50f, -19f, 100f, 34f, 14f, 0xff79768b)
        box(-50f, -22f, 100f, 34f, 14f, 0xffc9c7d4)
        cross(-32f, -5f, .66f)
        box(-12f, -9f, 9f, 3f, 1.5f, 0xff3b3a4c)
        box(3f, -9f, 9f, 3f, 1.5f, 0xff3b3a4c)
        for (x in listOf(-14f, 14f)) {
            dot(x, 8f, 7f, 0xff3b3a4c)
            dot(x, 8f, 4.6f, 0xff252433)
        }
        for ((x, y) in listOf(32f to -14f, 41f to -5f, 32f to 4f, 23f to -5f)) dot(x, y, 4.4f, 0xff2a2938)
        val ink = 0xfff5f2ff
        at(32f, -14f, .23f) { path(Keys.shape, ink, 6f) }
        dot(41f, -5f, 2.2f, ink, 1.2f)
        line(30.3f, 2.3f, 33.7f, 5.7f, ink, 1.2f); line(30.3f, 5.7f, 33.7f, 2.3f, ink, 1.2f)
        box(21.2f, -6.8f, 3.6f, 3.6f, .4f, ink, 1.2f)
    }

    /** A handheld held sideways: the screen between a d-pad and two slanted keys, with L and R on top. */
    private fun Circuit.wideHandheld() {
        box(-50f, -27f, 22f, 8f, 4f, 0xff6c6880)
        box(28f, -27f, 22f, 8f, 4f, 0xff6c6880)
        shell(-55f, -21f, 112f, 50f, 3f, 24f, 0xff79768b)
        shell(-57f, -24f, 112f, 50f, 3f, 24f, 0xffcfcce0)
        box(-27f, -18f, 52f, 36f, 4f, 0xff565567)
        box(-21f, -13f, 40f, 27f, 1f, 0xff2d293e)
        box(-19f, -11f, 36f, 23f, 1f, 0xff6f63c4)
        cross(-40f, -2f, .6f)
        dot(34f, 2f, 4.6f, 0xffd6356c)
        dot(44f, -6f, 4.6f, 0xffd6356c)
        repeat(2) { box(30f + it * 9, 13f, 6f, 2f, 1f, 0xff656074) }
    }

    private fun Circuit.handheld() {
        shell(-21f, -34f, 44f, 74f, 3f, 9f, 0xff858195)
        shell(-23f, -37f, 44f, 74f, 3f, 9f, 0xffe5e3ec)
        box(-19f, -31f, 36f, 30f, 4f, 0xff565567)
        box(-13f, -28f, 24f, 23f, 1f, 0xffa0ad67)
        box(-11f, -26f, 20f, 19f, 1f, 0xffbfda81)
        dot(-16f, -19f, 1f, 0xffff6473)
        cross(-12f, 12f, .56f)
        repeat(2) {
            dot(6f + it * 8, 15f - it * 5, 3.5f, 0xffd6356c)
            box(-8f + it * 9, 25f, 6f, 2f, 1f, 0xff656074)
        }
    }
}
