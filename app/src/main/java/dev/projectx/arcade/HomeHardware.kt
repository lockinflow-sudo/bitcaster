package dev.projectx.arcade

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.withScale

internal fun Context.housing() = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
    intArrayOf(ti(0xff212234.toInt()), ti(0xff0c0d18.toInt()))).apply {
    cornerRadius = dp(21).toFloat()
    setStroke(dp(1), ti(0xff8c80ac.toInt()))
}

internal fun Context.hardwareKey(title: String, primary: Boolean = false) =
    label(title, 16f, if (primary) 0xff092735.toInt() else Color.WHITE, true).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        val colors = if (primary) intArrayOf(0xffadfff1.toInt(), mint, 0xff36cfbc.toInt())
            else intArrayOf(0xff524e69.toInt(), 0xff363348.toInt(), 0xff272538.toInt())
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), if (primary) Color.WHITE else 0xff8d86a9.toInt())
        }
        elevation = dp(3).toFloat()
    }

internal abstract class Instrument(context: Context) : View(context) {
    private val brush = Circuit()
    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        canvas.withScale(density, density, 0f, 0f) {
            brush.draw(canvas) { paint(width / density, height / density) }
        }
    }
    abstract fun Circuit.paint(w: Float, h: Float)
}

internal class ConsoleMark(context: Context) : Instrument(context) {
    override fun Circuit.paint(w: Float, h: Float) {
        val cy = h / 2
        dot(21f, cy, 7f, 0xff070812)
        glow(21f, cy, 13f, 0x8862ffe0)
        dot(21f, cy, 3.4f, mint.toLong())
        label("P1", 41f, cy, 12f, mint.toLong(), true)
        mark(w / 2, cy, 18f)
    }
}

internal class SearchKey(context: Context) : Instrument(context) {
    override fun Circuit.paint(w: Float, h: Float) = at(w / 2, h / 2) {
        dot(-2f, -2f, 7.2f, 0xfff5f2ff, 2.3f)
        line(3f, 3f, 9.5f, 9.5f, 0xfff5f2ff, 2.5f)
    }
}

internal class EmptySlot(context: Context) : Instrument(context) {
    override fun Circuit.paint(w: Float, h: Float) = at(w / 2, h / 2, minOf(h / 230, w / 300)) {
        glow(0f, -18f, 138f, 0x808361ff)
        for (side in intArrayOf(-1, 1)) at(0f, 0f) {
            c.scale(side.toFloat(), 1f)
            for (i in 0..3) {
                val x = 101f + 7 * i
                val y = -49f + i * 9
                line(49f, y, x - 24, y, 0x99cbb6ff, 1.5f)
                line(x - 24, y, x, y + 24, 0x99cbb6ff, 1.5f)
                line(x, y + 24, x, 53f, 0x99cbb6ff, 1.5f)
                dot(x, 54f, 3f, 0xffc5acfb)
            }
        }
        box(-50f, 22f, 100f, 22f, 2f, 0xff1d3140)
        repeat(19) { box(-46f + it * 5, 34f, 3f, 9f, .3f, 0xffffce71) }
        box(-67f, -97f, 134f, 132f, 10f, 0xff241946)
        box(-67f, -100f, 134f, 129f, 9f, shader = fade(-100f, 129f, 0xffb49cff, 0xff7654de, 0xff472899))
        box(-67f, -100f, 134f, 129f, 9f, 0xffe4d9ff, 1.5f)
        repeat(3) { box(-43f, -91f + it * 6, 86f, 3f, 1f, 0xff372673) }
        box(-52f, -67f, 104f, 75f, 4f, 0xff191634)
        listOf(0xff9774ff, 0xffff8566, 0xffffd857).forEachIndexed { i, color ->
            line(-51f, -14f + i * 8, 51f, -58f + i * 8, color, 6f)
        }
        box(-20f, -50f, 40f, 40f, 6f, 0xff131126)
        box(-20f, -50f, 40f, 40f, 6f, mint.toLong(), 1.5f)
        box(-11f, -33f, 22f, 6f, 1f, mint.toLong())
        box(-3f, -41f, 6f, 22f, 1f, mint.toLong())
        box(-116f, 61f, 232f, 27f, 6f, 0xff0d0b19)
        box(-116f, 61f, 232f, 27f, 6f, 0xffc4b8fc, 2f)
        repeat(32) { box(-94f + it * 6, 75f, 3f, 7f, .5f, 0xffb8956c) }
        repeat(2) { i ->
            line(-8f, 94f + i * 9, 0f, 99f + i * 9, mint.toLong(), 2.6f)
            line(0f, 99f + i * 9, 8f, 94f + i * 9, mint.toLong(), 2.6f)
        }
    }
}

/** Cast symbol: an outline while games play on the phone, filled and lit once a TV is connected. */
internal class CastKey(context: Context) : Instrument(context) {
    private var tv: String? = null
    override fun Circuit.paint(w: Float, h: Float) =
        cast(w / 2, h / 2, 22f, tv != null, Player.P4.ink.toLong())

    fun bind(display: String?) {
        tv = display
        contentDescription = if (display == null) "Cast to a TV" else "Casting to $display. Options"
        invalidate()
    }
}

/** Settings: a gear with a chip at its hub, drawn in the board's own lines. */
internal class SettingsKey(context: Context) : Instrument(context) {
    init { contentDescription = "Settings" }
    override fun Circuit.paint(w: Float, h: Float) = at(w / 2, h / 2, 26f / 24f) {
        c.translate(-12f, -12f)
        path(gear, INK, 1.8f)
        box(9f, 9f, 6f, 6f, 1f, INK, 1.6f)
        for (i in listOf(10.5f, 13.5f)) {
            line(i, 9f, i, 7.6f, INK, 1.4f)
            line(i, 15f, i, 16.4f, INK, 1.4f)
            line(9f, i, 7.6f, i, INK, 1.4f)
            line(15f, i, 16.4f, i, INK, 1.4f)
        }
    }

    private companion object {
        const val INK = 0xffc3bbdf
        /** Eight square teeth around a 24-unit box. */
        val gear = Path().apply {
            val points = 32
            for (k in 0 until points) {
                val a = k * 2 * Math.PI / points - Math.PI / 2
                val r = if (k % 4 < 2) 10.0 else 7.6
                val x = (12 + r * Math.cos(a)).toFloat()
                val y = (12 + r * Math.sin(a)).toFloat()
                if (k == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
    }
}

/** The socket stays put as the labeled face sinks behind its lower edge. */
internal class ContactStrip(context: Context, private val resume: Boolean = false) : FrameLayout(context) {
    private var handheld = false
    /** A disc stands half out of a slot-loading drive, and sinks into it instead of a socket. */
    private var disc = false
    /** How far the disc has gone into the drive, from 0 to 1. */
    private var sink = 0f
    private val darkTitle = 0xff171329.toInt()
    private val darkBadge = 0xff231b36.toInt()
    private val title = context.label("", 18f, 0xff171329.toInt(), true).apply {
        maxLines = 1
        isAllCaps = true
    }
    private val badge = context.label("", 11f, 0xff231b36.toInt(), true).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        letterSpacing = .08f
    }
    private val play = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        addView(title)
        addView(badge)
    }
    private val menu = context.label("⋮", 24f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
    private val face = object : FrameLayout(context) {
        private val brush = Circuit()
        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val w = width / d
            val h = height / d
            val left = if (handheld) 20f else 27f
            canvas.withScale(d, d, 0f, 0f) {
                if (disc) {
                    brush.draw(canvas) { drive(w, h) }
                    return@withScale
                }
                brush.draw(canvas) {
                    val plastic = if (handheld) fade(0f, h, 0xffece8f5, 0xffaaa6bc, 0xff716c89)
                        else fade(0f, h, t(0xff78748b), t(0xff493f63), t(0xff25243b))
                    box(0f, 0f, w, h, 8f, shader = plastic)
                    box(.6f, .6f, w - 1, h - 1, 8f, 0xffbab5ce, 1.2f)
                    repeat(5) {
                        box(6f, h / 2 - 15 + it * 7, left - 12, 3f, 1.5f,
                            if (handheld) 0xff68647a else t(0xff151229))
                    }
                    box(left - 3, 2f, w - left - 39, h - 4, 6f, t(0xff100e24))
                    box(left, 5f, w - left - 45, h - 10, 4f, if (handheld) 0xff83dcff else t(0xffb69aff))
                    repeat(4) {
                        val x = w - 49 - it * 6
                        line(x, 5f, x - 18, h - 5, 0x2e151125, 3f)
                    }
                }
            }
        }
    }
    private val cartridgeSocket = context.round(0xff050411.toInt(), 11, if (resume) mint else ti(0xffb5a2fa.toInt()))
    private val socket = FrameLayout(context).apply {
        background = cartridgeSocket
        clipToOutline = true
        addView(object : Instrument(context) {
            override fun Circuit.paint(w: Float, h: Float) {
                if (disc) return
                val n = (w / 12).toInt()
                repeat(n) { box(w / 2 - n * 3 + it * 6, h - 11, 3f, 8f, .4f, 0xffdda762) }
            }
        })
        face.setWillNotDraw(false)
        face.addView(play, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            rightMargin = context.dp(48)
        })
        face.addView(menu, LayoutParams(context.dp(48), LayoutParams.MATCH_PARENT, Gravity.END))
        addView(face, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            setMargins(context.dp(4), context.dp(4), context.dp(4), context.dp(10))
        })
    }

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    /** Rays of colour around the disc's centre. The canvas is moved there before drawing. */
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = SweepGradient(0f, 0f, intArrayOf(0xff90d8ff.toInt(), 0xfff2b6ec.toInt(), 0xfffffad1.toInt(),
            0xffb0f7ef.toInt(), 0xffffffff.toInt(), 0xffb6c6ff.toInt(), 0xfff1ccff.toInt(), 0xff92e9ff.toInt(),
            0xffffeeb0.toInt(), 0xff90d8ff.toInt()), null)
    }

    /**
     * A slot-loading drive seen from the front and a little above. The disc lies flat in the slot with its
     * front edge out over the lip, and slides back into the dark as it loads.
     */
    private fun Circuit.drive(w: Float, h: Float) {
        box(0f, 0f, w, h, 12f, shader = fade(0f, h, 0xff6f6b85, 0xff3a3752, 0xff1d1b2c))
        box(.6f, .6f, w - 1.2f, h - 1.2f, 12f, if (resume) mint.toLong() else 0xffbab5ce, 1.2f)
        val inside = OPEN_BOTTOM - OPEN_TOP
        box(14f, OPEN_TOP, w - 28, inside, 8f, 0xff05050c)
        // The disc spans the slot, just short of its ends.
        val rx = w / 2 - 20
        val cy = DISC_Y - sink * (DISC_Y - OPEN_TOP + DISC_RY + 2)
        c.save()
        // Nothing shows past the back of the opening.
        c.clipRect(0f, OPEN_TOP, w, h)
        c.translate(w / 2, cy)
        c.scale(1f, DISC_RY / rx)
        c.drawCircle(0f, 0f, rx, shine)
        c.drawCircle(0f, 0f, rx, ring.apply { strokeWidth = 2.4f; color = 0xffceebfa.toInt() })
        c.drawCircle(0f, 0f, rx - 6, ring.apply { strokeWidth = 2.6f; color = 0x85ffffff.toInt() })
        dot(0f, 0f, 17f, 0x66ffffff)
        dot(0f, 0f, 17f, 0x9944416d, 1.5f)
        dot(0f, 0f, 7f, 0xff1d1b2c)
        c.restore()
        // The back of the slot is in shadow, so the disc darkens as it goes in.
        box(14f, OPEN_TOP, w - 28, inside * .75f, 8f, shader = fade(OPEN_TOP, inside * .75f, 0xff05050c, 0x0005050c))
        line(16f, OPEN_BOTTOM + 1.5f, 30f, OPEN_BOTTOM + 1.5f, 0x55cfcee4, 1f)
        line(w - 30, OPEN_BOTTOM + 1.5f, w - 16, OPEN_BOTTOM + 1.5f, 0x55cfcee4, 1f)
        // The drive light.
        val led = mint.toLong()
        glow(w - 24, OPEN_BOTTOM + 7, 8f, led and 0x88ffffff)
        box(w - 31, OPEN_BOTTOM + 6, 14f, 2f, 1f, led)
    }

    init {
        addView(socket, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(72), Gravity.CENTER))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        socket.layoutParams.width = if (disc) width else if (handheld) (width * .68f).toInt().coerceAtLeast(context.dp(205))
            .coerceAtMost(width) else width
        socket.layoutParams.height = context.dp(if (handheld) 62 else if (disc) DISC_ROW.toInt() else 72)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun bind(game: LibraryGame, launch: () -> Unit, options: () -> Unit) {
        handheld = game.console == Console.GAME_BOY || game.console == Console.GBA
        disc = game.console.disc
        socket.background = if (disc) null else cartridgeSocket
        socket.clipToOutline = !disc
        // On a disc the title is printed on the drive's front panel, under the slot.
        val below = context.dp(if (disc) PANEL.toInt() else 0)
        play.setPadding(context.dp(if (disc) 18 else if (handheld) 26 else 35), below, context.dp(2), 0)
        title.textSize = if (handheld || disc) 15f else 18f
        title.setTextColor(if (disc) 0xfff5f2ff.toInt() else darkTitle)
        badge.setTextColor(if (disc) 0xffc4c1d6.toInt() else darkBadge)
        (face.layoutParams as LayoutParams).setMargins(
            context.dp(if (disc) 0 else 4), context.dp(if (disc) 0 else 4),
            context.dp(if (disc) 0 else 4), context.dp(if (disc) 0 else 10))
        title.text = game.title
        badge.text = game.badge
        menu.setTextColor(if (handheld) darkTitle else Color.WHITE)
        (menu.layoutParams as LayoutParams).topMargin = below
        play.contentDescription = (if (resume) "Resume " else "Play ") + game.title + ", " + game.badge
        face.animate().cancel()
        face.translationY = 0f
        sinking?.cancel()
        sink = 0f
        play.isEnabled = true
        play.tap {
            play.isEnabled = false
            play.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            val done = {
                if (isAttachedToWindow && isShown && hasWindowFocus()) launch()
                play.isEnabled = true
                face.translationY = 0f
                sink = 0f
                face.invalidate()
            }
            if (disc) {
                // The drive stays put and draws the disc in.
                sinking = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 420
                    interpolator = android.view.animation.AccelerateInterpolator()
                    addUpdateListener { sink = it.animatedValue as Float; face.invalidate() }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) = done()
                    })
                    start()
                }
            } else {
                face.translationY = context.dp(5).toFloat()
                face.animate().translationY(socket.height.toFloat()).setDuration(220).withEndAction(done).start()
            }
        }
        menu.contentDescription = "Options for " + game.files.game.name
        menu.tap(options)
        face.invalidate()
        requestLayout()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (handheld) {
            val d = resources.displayMetrics.density
            val edge = socket.left / d
            canvas.withScale(d, d, 0f, 0f) {
                traces.draw(canvas) {
                    repeat(3) {
                        val y = height / (2 * d) + (it - 1) * 5
                        line(4f, y, edge, y, t(0x749788c7))
                        line(width / d - edge, y, width / d - 4, y, t(0x749788c7))
                    }
                }
            }
        }
        super.dispatchDraw(canvas)
    }
    private val traces = Circuit()
    private var sinking: android.animation.ValueAnimator? = null

    companion object {
        /** The slot's opening, in dp from the top of the drive. */
        private const val OPEN_TOP = 12f
        private const val OPEN_BOTTOM = 26f
        /** The disc's centre, and how thin it looks from front to back. */
        private const val DISC_Y = 23f
        private const val DISC_RY = 11f
        /** Where the title starts, under the disc. */
        private const val PANEL = 40f
        /** A disc and its drive need a taller row than a cartridge. */
        private const val DISC_ROW = 90f

        /** The height, in dp, of a library row or the resume slot, given its height for a cartridge. */
        fun rowHeight(console: Console, cartridge: Int) =
            if (console.disc) cartridge + (DISC_ROW - 72f).toInt() else cartridge
    }
}
