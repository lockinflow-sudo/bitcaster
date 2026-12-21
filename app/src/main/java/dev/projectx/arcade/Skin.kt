package dev.projectx.arcade

import android.content.Context
import kotlin.math.abs

internal class Swatch(val name: String, val color: Int)

/**
 * The material of the shell around the game and the library, in the colour the player picks. The library's
 * panels are drawn in Afterglow's purple and moved to that colour.
 */
internal enum class Skin(val key: String, val title: String, val about: String, val presets: List<Swatch>,
    private val saturation: ClosedFloatingPointRange<Float>, val lightness: ClosedFloatingPointRange<Float>) {
    AFTERGLOW("afterglow", "Afterglow", "Tinted resin over a circuit board", listOf(
        Swatch("Ultraviolet", 0xff734ce7.toInt()), Swatch("Glacier", 0xff2c93dd.toInt()),
        Swatch("Lagoon", 0xff24b29f.toInt()), Swatch("Ruby", 0xffd8315b.toInt()),
        Swatch("Amber", 0xffe48525.toInt()), Swatch("Smoke", 0xff737c96.toInt()),
        Swatch("Orchid", 0xffbc4bd2.toInt()), Swatch("Cobalt", 0xff3c5de2.toInt()),
    ), 0.06f..1f, 0.3f..0.66f);
    /** The colour this skin starts in. */
    val reference get() = presets[0].color

    /** Keeps a picked colour in the range where this material still looks like itself. */
    fun fit(color: Int): Int {
        val (h, s, l) = hsl(color)
        return color(h, s.coerceIn(saturation), l.coerceIn(lightness))
    }

    /** Saturation for a colour picked by hue alone. */
    val custom get() = (saturation.start + saturation.endInclusive) / 2

    fun swatch(color: Int) = presets.firstOrNull { it.color == color }
}

/** Moves a colour from the skin's reference hue, saturation and lightness to the chosen one. */
internal class Tint(reference: Int, chosen: Int) {
    private val from = hsl(reference)
    private val to = hsl(chosen)
    private val identity = reference == chosen

    fun of(color: Long): Long = if (identity) color else (of(color.toInt()).toLong() and 0xffffffff)

    fun of(color: Int): Int {
        if (identity) return color
        val alpha = color ushr 24
        val (h, s, l) = hsl(color)
        val saturation = (s * to.second / from.second.coerceAtLeast(.01f)).coerceIn(0f, 1f)
        val lightness = if (to.third >= from.third) l + (1 - l) * (to.third - from.third) / (1 - from.third)
            else l * to.third / from.third
        return (alpha shl 24) or (color(h + to.first - from.first, saturation, lightness.coerceIn(0f, 1f)) and 0xffffff)
    }

    /** True when [hue] is within [range] degrees of the chosen hue, so a fixed colour can step aside. */
    fun near(hue: Float, range: Float) = abs(((to.first - hue + 540) % 360) - 180) < range
    val hue get() = to.first
}

/** The current skin and colour, shared by every screen. Saved per skin, so each skin keeps its own colour. */
internal object Skins {
    var skin = Skin.AFTERGLOW
        private set
    var color = skin.reference
        private set
    var tint = Tint(Skin.AFTERGLOW.reference, color)
        private set

    /** Colours drawn every frame, worked out once per change. */
    var faces = faces()
        private set

    private var loaded = false
    private const val PREFS = "skin"

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        skin = Skin.entries.firstOrNull { it.key == prefs.getString("skin", null) } ?: Skin.AFTERGLOW
        apply(prefs.getInt("color.${skin.key}", skin.reference))
    }

    fun colorOf(context: Context, which: Skin) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("color.${which.key}", which.reference)

    fun choose(context: Context, which: Skin, picked: Int) {
        val fitted = which.fit(picked).let { if (which.swatch(picked) != null) picked else it }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("skin", which.key).putInt("color.${which.key}", fitted).apply()
        skin = which
        apply(fitted)
    }

    private fun apply(picked: Int) {
        color = picked
        tint = Tint(Skin.AFTERGLOW.reference, picked)
        faces = faces()
    }

    val summary get() = skin.swatch(color)?.name ?: "Your colour"

    /** A and B caps: top, middle, low and base shades. B follows the colour; A stays teal unless that clashes. */
    class Faces(val a: LongArray, val b: LongArray)
    private fun faces(): Faces {
        val teal = longArrayOf(0xffbcffef, 0xff33e2c8, 0xff0a958e, 0xff004a4e)
        val violet = longArrayOf(0xffe4d6ff, 0xff997dff, 0xff6741dc, 0xff341778)
        val b = LongArray(4) { tint.of(violet[it]) }
        val a = if (tint.near(172f, 40f)) {
            val away = Tint(0xff33e2c8.toInt(), color(tint.hue + 150, .72f, .55f))
            LongArray(4) { away.of(teal[it]) }
        } else teal
        return Faces(a, b)
    }
}

/** Shorthand for a colour in the current skin's tint. */
internal fun t(color: Long) = Skins.tint.of(color)
internal fun ti(color: Int) = Skins.tint.of(color)

internal fun hsl(color: Int): Triple<Float, Float, Float> {
    val r = (color shr 16 and 0xff) / 255f
    val g = (color shr 8 and 0xff) / 255f
    val b = (color and 0xff) / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val l = (max + min) / 2
    if (max == min) return Triple(0f, 0f, l)
    val d = max - min
    val s = if (l > .5f) d / (2 - max - min) else d / (max + min)
    val h = when (max) {
        r -> (g - b) / d + (if (g < b) 6 else 0)
        g -> (b - r) / d + 2
        else -> (r - g) / d + 4
    } * 60
    return Triple(h, s, l)
}

internal fun color(hue: Float, s: Float, l: Float): Int {
    val h = ((hue % 360) + 360) % 360
    val a = s * minOf(l, 1 - l)
    fun f(n: Int): Int {
        val k = (n + h / 30) % 12
        val v = l - a * maxOf(-1f, minOf(k - 3, 9 - k, 1f))
        return (v * 255 + .5f).toInt().coerceIn(0, 255)
    }
    return (0xff shl 24) or (f(0) shl 16) or (f(8) shl 8) or f(4)
}
