package dev.projectx.arcade

import android.graphics.*
import kotlin.math.min
import kotlin.random.Random

enum class Player(val ink: Int) {
    P1(0xff62ffe0.toInt()), P2(0xffff8566.toInt()), P3(0xffffd857.toInt()), P4(0xffc7a2ff.toInt())
}

internal object Shell {
    const val FALLBACK = 36f
    /** Centre of a corner screw: tucked into the rounded corner, clear of the inner rim. */
    fun screw(corner: Float) = if (corner <= 26f) 23f else corner - (corner - 23f) / 1.4142f
    /** Content that must not cover the screws starts this far from a corner edge. */
    fun clear(corner: Float) = screw(corner) + 15f
}

/** Canvas coordinates are dp. Rasterize the board once per size, including its resin and reflections. */
internal class Circuit(private var canvas: Canvas? = null) {
    val c get() = checkNotNull(canvas)
    inline fun draw(target: Canvas, draw: Circuit.() -> Unit) {
        canvas = target
        try { draw() } finally { canvas = null }
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val mono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private fun ink(color: Long, line: Float, shader: Shader?): Paint = p.apply {
        this.shader = shader
        this.color = color.toInt()
        style = if (line > 0) Paint.Style.STROKE else Paint.Style.FILL
        strokeWidth = line
    }

    fun box(x: Float, y: Float, w: Float, h: Float, r: Float, color: Long = 0xffffffff, line: Float = 0f, shader: Shader? = null) =
        c.drawRoundRect(x, y, x + w, y + h, r, r, ink(color, line, shader))
    /** A rounded box whose top and bottom corners differ. */
    fun shell(x: Float, y: Float, w: Float, h: Float, top: Float, bottom: Float, color: Long = 0xffffffff,
              line: Float = 0f, shader: Shader? = null) = c.drawPath(Path().apply {
        addRoundRect(RectF(x, y, x + w, y + h), floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom),
            Path.Direction.CW)
    }, ink(color, line, shader))
    fun dot(x: Float, y: Float, r: Float, color: Long = 0xffffffff, line: Float = 0f, shader: Shader? = null) =
        c.drawCircle(x, y, r, ink(color, line, shader))
    fun path(shape: Path, color: Long, line: Float = 0f, shader: Shader? = null) =
        c.drawPath(shape, ink(color, line, shader))
    fun line(x: Float, y: Float, x2: Float, y2: Float, color: Long, width: Float = 1f) =
        c.drawLine(x, y, x2, y2, ink(color, width, null))
    fun arc(r: Float, start: Float, sweep: Float, color: Long, width: Float) =
        c.drawArc(-r, -r, r, r, start, sweep, false, ink(color, width, null))
    fun label(value: String, x: Float, y: Float, size: Float, color: Long, fixed: Boolean = false, limit: Float = Float.MAX_VALUE) {
        text.color = color.toInt()
        text.typeface = if (fixed) mono else Typeface.DEFAULT_BOLD
        text.textSize = size
        val shown = if (text.measureText(value) > limit)
            value.take(text.breakText(value, true, (limit - text.measureText("…")).coerceAtLeast(0f), null)) + "…" else value
        c.drawText(shown, x, y - (text.ascent() + text.descent()) / 2, text)
    }
    /**
     * Fits [value] across [limit]: shrinks it down to [smallest], then breaks it over two lines centred on [y].
     * Only a title too long for two lines at [smallest] is shortened.
     */
    fun fit(value: String, x: Float, y: Float, size: Float, smallest: Float, color: Long, fixed: Boolean, limit: Float) {
        text.typeface = if (fixed) mono else Typeface.DEFAULT_BOLD
        text.textSize = size
        val width = text.measureText(value)
        if (width <= limit) return label(value, x, y, size, color, fixed)
        val shrunk = size * limit / width * .98f
        if (shrunk >= smallest) return label(value, x, y, shrunk, color, fixed)
        text.textSize = smallest
        val fits = text.breakText(value, true, limit, null)
        if (fits >= value.length) return label(value, x, y, smallest, color, fixed)
        val space = value.lastIndexOf(' ', fits)
        val end = if (space > 0) space else fits
        val gap = smallest * .62f
        label(value.substring(0, end).trimEnd(), x, y - gap, smallest, color, fixed, limit)
        label(value.substring(end).trimStart(), x, y + gap, smallest, color, fixed, limit)
    }
    fun fade(y: Float, h: Float, vararg colors: Long) =
        LinearGradient(0f, y, 0f, y + h, colors.ints(), null, Shader.TileMode.CLAMP)
    fun radial(x: Float, y: Float, r: Float, vararg colors: Long) =
        RadialGradient(x, y, r, colors.ints(), null, Shader.TileMode.CLAMP)
    private fun LongArray.ints() = IntArray(size) { this[it].toInt() }
    fun glow(x: Float, y: Float, r: Float, color: Long) =
        dot(x, y, r, shader = radial(x, y, r, color, color and 0xffffff))
    private val traceInk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val bc = Path().apply {
        moveTo(25f, 35f); lineTo(25f, 65f)
        moveTo(25f, 35f); lineTo(39f, 35f); lineTo(43f, 39f); lineTo(43f, 46f); lineTo(39f, 50f); lineTo(25f, 50f)
        moveTo(25f, 50f); lineTo(40f, 50f); lineTo(44f, 54f); lineTo(44f, 61f); lineTo(40f, 65f); lineTo(25f, 65f)
        moveTo(74f, 35f); lineTo(59f, 35f); lineTo(54.5f, 39.5f); lineTo(54.5f, 60.5f); lineTo(59f, 65f); lineTo(74f, 65f)
    }
    private fun trace(shape: Path, color: Long, width: Float) =
        c.drawPath(shape, traceInk.apply { this.color = color.toInt(); strokeWidth = width })
    private fun wave(r: Float, half: Float, color: Long, width: Float) =
        c.drawArc(63.5f - r, 50f - r, 63.5f + r, 50f + r, -half, half * 2, false,
            traceInk.apply { this.color = color.toInt(); strokeWidth = width })

    /** The BitCaster mark (same art as the launcher icon), centred on x,y; the letters are about [height] tall. */
    fun mark(x: Float, y: Float, height: Float) = at(x, y, height / 36f) {
        c.translate(-49.5f, -50f)
        trace(bc, 0x3362ffe0, 9.4f)
        trace(bc, 0xff62ffe0, 5.8f)
        trace(bc, 0x66dcfff8, 1.4f)
        for ((px, py) in listOf(25f to 35f, 25f to 50f, 25f to 65f, 74f to 35f, 74f to 65f)) {
            dot(px, py, 3.2f, 0xff62ffe0)
            dot(px, py, 1.2f, 0xff0e0e18)
        }
        dot(63.5f, 50f, 4.6f, 0x38ffd857)
        for ((r, half) in listOf(7f to 44f, 12.4f to 38f)) {
            wave(r, half, 0x38ffd857, 5.6f)
            wave(r, half, 0xffffd857, 2.9f)
        }
        dot(63.5f, 50f, 2.8f, 0xffffd857)
        dot(63.5f, 50f, .95f, 0xff0e0e18)
    }

    inline fun at(x: Float, y: Float, scale: Float = 1f, draw: Circuit.() -> Unit) {
        c.save()
        c.translate(x, y)
        c.scale(scale, scale)
        draw()
        c.restore()
    }

    private fun chip(x: Float, y: Float, w: Float, h: Float) {
        box(x, y, w, h, 3f, 0xff080817)
        box(x + 3, y + 3, w - 6, h - 6, 2f, t(0xff242339))
        dot(x + 8, y + 8, 2f, 0xff696881)
        for (i in 1 until (w / 5).toInt()) for (j in listOf(y - 5, y + h)) {
            box(x + 5 * i, j, 2.6f, 5f, .45f, 0xffa79fac)
        }
        for (i in 1 until (h / 5).toInt()) for (j in listOf(x - 5, x + w)) {
            box(j, y + 5 * i, 5f, 2.6f, .45f, 0xff948ea2)
        }
    }

    private fun bolt(x: Float, y: Float) = at(x, y) {
        dot(0f, 0f, 11f, t(0x44998be1))
        dot(0f, 0f, 11f, t(0x77c3a2fc), 1f)
        dot(0f, 1f, 7.8f, 0x99000000)
        dot(0f, 0f, 6f, shader = fade(-6f, 12f, 0xffe1e1ee, 0xff575765, 0xff98949c, 0xff303039))
        c.rotate((x * y) % 85)
        box(-4f, -1f, 8f, 2f, .4f, 0xff17161f)
        box(-1f, -4f, 2f, 8f, .4f, 0xff17161f)
    }

    /** corner is the phone screen's own corner radius in dp, so the shell's rim and screws follow the glass. */
    fun board(w: Float, h: Float, layout: PadLayout? = null, corner: Float = Shell.FALLBACK) {
        val random = Random(711)
        c.drawColor(ti(0xff221f40.toInt()))
        for (i in 0..(w / 10).toInt()) {
            val x = i * 10f
            val turn = random.nextFloat() * 42 - 21
            val y = h * random.nextFloat()
            path(Path().apply {
                moveTo(x, 0f); lineTo(x, y); lineTo(x + turn, y + 30); lineTo(x + turn, h)
            }, t(0x526f76a1), 1.1f)
        }
        repeat((w * h / 1500).toInt()) {
            val x = 14f + random.nextFloat() * (w - 28)
            val y = 14f + random.nextFloat() * (h - 28)
            if (it % 4 == 0) {
                dot(x, y, 3.1f, 0xff0f0b1b)
                dot(x, y, 3.1f, 0xffa696ac, 1f)
            } else {
                box(x, y, 9f, 4f, .7f, if (it % 2 == 0) t(0xff171629) else 0xffa38e7b)
                box(x, y, 2f, 4f, .5f, 0xffb6acbb)
                box(x + 7, y, 2f, 4f, .5f, 0xffb6acbb)
            }
        }
        val mid = layout?.pad?.cy ?: h * .65f
        val offset = if (layout?.wide == true) w * .4f else w * .33f
        for (sign in intArrayOf(-1, 1)) {
            at(w / 2, mid) {
                c.scale(sign.toFloat(), 1f)
                for (i in 0..8) {
                    val dx = offset - i * 3.4f
                    val dy = min(136f, h - mid - 26) - i * 3.4f
                    path(Path().apply {
                        moveTo(0f, dy); lineTo(dx - 35, dy); lineTo(dx, dy - 35)
                        lineTo(dx, -88f); lineTo(dx - 34, -122f)
                    }, if (i % 3 == 0) t(0xffbcaaa9) else t(0xff928cc3), 1f)
                    dot(dx - 34, -122f, 2f, 0xff161621)
                }
            }
        }
        chip(38f, mid - 144, 54f, 36f)
        chip(w - 78, mid + 72, 40f, 34f)
        val socket = if (layout == null || layout.wide) 95f else layout.pad.h / 2 + 28
        for (x in listOf(33f, w - 33f)) for (y in listOf(mid - socket, mid + socket)) {
            dot(x, y, 10f, 0xff131122)
            dot(x, y, 10f, t(0xffb0a3f0), 1.5f)
            dot(x, y, 7.5f, shader = fade(y - 7, 15f, 0xff515370, 0xff0c0d1d))
            dot(x, y, 3.8f, 0xffc1aab6)
        }
        box(0f, 0f, w, h, 0f, shader = fade(0f, h, t(0x7a734ce7), t(0x72332064), t(0x75403267), t(0x75100c2c)))
        box(0f, 0f, w, h, 0f, shader = LinearGradient(0f, 0f, w, 0f,
            longArrayOf(t(0x30d0b5ff), 0x02ffffff, t(0x30130021), t(0x129986ff), t(0x32bb83ff)).ints(), null, Shader.TileMode.CLAMP))
        for (edge in listOf(0f, w)) {
            glow(edge, h * .43f, 160f, t(0x889959ff))
            glow(edge, h * .75f, 120f, t(0x996333ef))
            val inner = if (edge == 0f) 24f else w - 24
            box(min(edge, inner), 0f, 24f, h, 0f, shader = LinearGradient(edge, 0f, inner, 0f,
                longArrayOf(t(0x99170938), t(0x50bb90ff), t(0x008b56d9)).ints(), null, Shader.TileMode.CLAMP))
        }
        box(3f, 3f, w - 6, h - 6, maxOf(corner - 3, 12f), t(0x66dfd0ff), 3f)
        box(10f, 10f, w - 20, h - 20, maxOf(corner - 10, 8f), t(0x7d0b0729), 3f)
        val k = Shell.screw(corner)
        for (x in listOf(k, w - k)) for (y in listOf(k, h - k)) bolt(x, y)
        // Landscape: the speaker grille sits above the d-pad. Shoulder keys take its place.
        if (layout != null && layout.wide && layout.shoulders.isEmpty()) at(layout.select.cx, 2 * layout.pad.cy - layout.select.cy) {
            for (i in -3..3) {
                val width = 46f - kotlin.math.abs(i) * 9
                box(-width / 2, i * 7f - 2.2f, width, 4.4f, 2.2f, t(0xff100a23))
                box(-width / 2, i * 7f - 2.2f, width, 4.4f, 2.2f, t(0xff8a75c6), 1f)
            }
        }
    }

    fun bezel(l: PadLayout, player: Player, casting: Boolean = false, remote: Boolean = false,
        assigned: Boolean = !remote, lobby: Lobby? = null) {
        val b = l.bezel
        val accent = player.ink.toLong()
        glow(b.cx, b.bottom, b.w * .56f, t(0x50cb56ff))
        val s = l.screen
        // Like a handheld's glass: round on top, and at the bottom only as round as still keeps the
        // whole (rectangular) game picture inside the inner edge.
        val px = s.x - b.x - 3
        val py = b.bottom - s.bottom - 3
        val low = if (px <= 0 || py <= 0) 3f else min(23f, px + py + kotlin.math.sqrt(2 * px * py)) + 3
        shell(b.x - 2, b.y - 2, b.w + 4, b.h + 7, 28f, low + 2, 0x79000000)
        shell(b.x, b.y, b.w, b.h, 26f, low, shader = fade(b.y, b.h, 0xff696973, 0xff0e0e18, 0xff08090b))
        shell(b.x, b.y, b.w, b.h, 26f, low, 0xff06060c, 2.2f)
        shell(b.x + 3, b.y + 3, b.w - 6, b.h - 6, 23f, low - 3, 0xff0e0e18)
        shell(b.x + 3, b.y + 3, b.w - 6, b.h - 6, 23f, low - 3, 0x29ffffff, 1f)
        box(s.x - 2, s.y - 2, s.w + 4, s.h + 4, 6f, 0xff020308)
        box(s.x - 2, s.y - 2, s.w + 4, s.h + 4, 6f, 0x28ffffff, 1f)
        at(b.cx, (s.y + b.y) / 2, min(1f, b.w / 208f)) {
            mark(0f, 0f, 11f)
        }
        // Leave room for the logo on narrow landscape bezels.
        val scale = min(1f, b.w / 208f)
        if (lobby != null) {
            // Clear of the rounded corner, which reaches further in the closer the icons are to the top.
            val rise = (26 - ((s.y - b.y) / 2 - 7 * scale)).coerceIn(0f, 23f)
            val left = 26 - kotlin.math.sqrt(23 * 23 - rise * rise) + 6 + 8 * scale
            at(b.x + left, (s.y + b.y) / 2, scale) { players(lobby, 10f, (b.w / 2 - left) / scale - 22) }
        } else at(b.x + 20 * scale, (s.y + b.y) / 2, scale) {
            dot(0f, 0f, 6f, 0xff030308)
            glow(0f, 0f, 11f, 0x805fffe0)
            dot(0f, 0f, 3f, accent)
            label(if (assigned) player.name else "PAD", 18f, 0f, 10f, accent, true)
        }
        if (!remote) at(b.right - l.castWidth / 2, (s.y + b.y) / 2, min(1f, b.w / 208f)) {
            cast(0f, 0f, 17f, casting, 0xaaeeeeee)
        }
    }

    /** Each player's number and what they hold: a gamepad, or a phone or tablet. Shrinks to fit [room]. */
    fun players(lobby: Lobby, size: Float, room: Float) {
        val unit = size / 10
        at(0f, 0f, unit * min(1f, room / (unit * players(lobby, false)))) { players(lobby, true) }
    }

    /** Returns the width. */
    private fun players(lobby: Lobby, draw: Boolean): Float {
        var x = -8f
        for (player in Player.entries) {
            val kind = lobby.seats.getOrNull(player.ordinal)?.kind
            if (kind == null && player != Player.P1) continue
            if (x > -8f) x += 9
            val ink = player.ink.toLong()
            if (player == Player.P1) lobby.me?.let { me ->
                if (draw) device(me, x, ink)
                x += me.span + 3
            }
            if (kind != null) {
                if (draw) device(kind, x, ink)
                x += kind.span + 3
            }
            if (draw) label(player.name, x + 6, 0f, 10f, ink, true)
            x += 12
        }
        return x + 8
    }

    private val Kind.span get() = if (this == Kind.GAMEPAD) 16f else 8.5f

    private fun device(kind: Kind, left: Float, ink: Long) = at(left + kind.span / 2, 0f) {
        glow(0f, 0f, 14f, ink and 0x60ffffff)
        if (kind == Kind.GAMEPAD) {
            box(-8f, -4.5f, 16f, 8f, 4f, ink)
            box(-8f, -1f, 5.5f, 7f, 2.7f, ink)
            box(2.5f, -1f, 5.5f, 7f, 2.7f, ink)
            box(-6f, -1.2f, 4.4f, 1.4f, .3f, 0xff0e0e18)
            box(-4.5f, -2.7f, 1.4f, 4.4f, .3f, 0xff0e0e18)
            dot(3f, .3f, 1f, 0xff0e0e18)
            dot(5.2f, -1.4f, 1f, 0xff0e0e18)
        } else {
            val w = kind.span
            box(-w / 2, -7f, w, 14f, 1.8f, ink)
            box(-w / 2 + 1.3f, -5.4f, w - 2.6f, 9.4f, .5f, 0xff0e0e18)
            box(-1.4f, 5f, 2.8f, 1f, .5f, 0xff0e0e18)
        }
    }

    /** The standard cast symbol, centred on (x, y). Lit and filled while the game is on a TV. */
    fun cast(x: Float, y: Float, size: Float, on: Boolean, idle: Long) = at(x, y, size / 22f) {
        c.translate(-12f, -12f)
        if (on) {
            glow(12f, 12f, 17f, 0x6662ffe0)
            path(Keys.castScreen, 0xff62ffe0)
        }
        path(Keys.cast, if (on) 0xff62ffe0 else idle)
    }
}
