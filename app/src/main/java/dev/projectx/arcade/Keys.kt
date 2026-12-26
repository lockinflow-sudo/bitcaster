package dev.projectx.arcade

import android.graphics.Path
import androidx.core.graphics.PathParser

internal object Keys {
    /** Material "cast" outline, 24-unit box. */
    val cast = PathParser.createPathFromPathData(
        "M1 18v3h3c0-1.66-1.34-3-3-3zm0-4v2c2.76 0 5 2.24 5 5h2c0-3.87-3.13-7-7-7zm0-4v2c4.97 0 9 4.03 9 9h2" +
            "c0-6.08-4.93-11-11-11zm20-7H3c-1.1 0-2 .9-2 2v3h2V5h18v14h-7v2h7c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z"
    )
    /** Fills the cast screen while connected. */
    val castScreen = PathParser.createPathFromPathData("M5 7v1.63c3.96 1.28 7.09 4.41 8.37 8.37H19V7H5z")
    val cross = PathParser.createPathFromPathData(
        "M-9 -32 H9 Q12 -32 12 -29 V-15 Q12 -12 15 -12 H29 Q32 -12 32 -9 V9 Q32 12 29 12 " +
            "H15 Q12 12 12 15 V29 Q12 32 9 32 H-9 Q-12 32 -12 29 V15 Q-12 12 -15 12 H-29 " +
            "Q-32 12 -32 9 V-9 Q-32 -12 -29 -12 H-15 Q-12 -12 -12 -15 V-29 Q-12 -32 -9 -32Z"
    )
    val triangle = Path().apply { moveTo(-5f, -20f); lineTo(0f, -26f); lineTo(5f, -20f); close() }
    /** The PlayStation triangle, centred on its middle. */
    val shape = Path().apply { moveTo(0f, -12f); lineTo(12f, 9f); lineTo(-12f, 9f); close() }
}

/** The lit trace from the d-pad (side 0) or the face keys, down and across to the lever that sits under it. */
internal fun PadLayout.lead(side: Int): Path {
    val sign = if (side == 0) 1 else -1
    val key = if (side == 0) pad else b
    val lever = if (side == 0) select else start
    val bend = lever.y - 12
    return Path().apply {
        moveTo(key.cx, key.cy)
        lineTo(key.cx, bend - 8)
        lineTo(key.cx + if (lever.cx < key.cx) -8 else 8, bend)
        lineTo(lever.cx - 30 * sign, bend)
        lineTo(lever.cx - 30 * sign, lever.cy)
    }
}

internal fun Circuit.sockets(l: PadLayout) {
    val d = l.pad
    dot(d.cx, d.cy, d.w / 2 + 8, t(0x9e090918))
    dot(d.cx, d.cy, d.w / 2 + 8, t(0x70c4a6fb), 2.8f)
    dot(d.cx, d.cy, d.w / 2 + 3, 0xff0b0a12, 2f)
    for (key in listOfNotNull(l.a, l.b, l.x, l.y)) {
        val r = key.w / 2
        dot(key.cx, key.cy, r + 7, t(0x88121124))
        dot(key.cx, key.cy, r + 7, t(0x8ccaaaf3), 1.8f)
        dot(key.cx, key.cy + 2, r + 4, 0x55ffffff)
        dot(key.cx, key.cy, r + 4, 0xff030308)
    }
}

internal fun Circuit.face(key: Box, name: String, a: Boolean, press: Float, accent: Long) = at(key.cx, key.cy, key.w / 70f) {
    val shades = if (a) Skins.faces.a else Skins.faces.b
    val top = shades[0]
    val mid = shades[1]
    val lo = shades[2]
    val base = shades[3]
    if (press > 0f) {
        glow(0f, 0f, 55f, accent and 0x99ffffff)
        dot(0f, 0f, 37f, accent)
    }
    at(0f, -3 + 5.7f * press, 1 - .045f * press) {
        dot(0f, 5 * (1 - press), 34f, base)
        dot(0f, 0f, 34f, shader = radial(-12f, -22f, 64f, top, mid, lo, base))
        dot(0f, 0f, 34f, top, 1.1f)
        dot(0f, 0f, 30f, shader = radial(8f, 18f, 56f, mid, lo, base))
        dot(0f, 0f, 30f, 0x68ffffff, 1f)
        arc(31.7f, 217f, 78f, 0xbeffffff, 2.4f)
        arc(29f, 22f, 90f, top, 1.8f)
        if (!symbol(name, 0f, 2.5f, 0x44000000)) label(name, 0f, 2.5f, 29f, 0x44000000)
        if (!symbol(name, 0f, .8f, 0xfff8ffff)) label(name, 0f, .8f, 29f, 0xfff8ffff)
    }
}

internal fun Circuit.dpad(d: Box, dx: Int, dy: Int, accent: Long) = at(d.cx, d.cy, d.w / 64f) {
    path(Keys.cross, 0xff040408, 4.7f)
    c.translate(dx.toFloat(), dy + if (dx != 0 || dy != 0) .45f else -1.7f)
    path(Keys.cross, 0xffffffff, shader = fade(-32f, 64f, 0xff515064, 0xff292b38, 0xff20212e, 0xff101117))
    path(Keys.cross, 0xff787688, 1f)
    repeat(4) {
        val active = when (it) { 0 -> dy < 0; 1 -> dx > 0; 2 -> dy > 0; else -> dx < 0 }
        if (active) {
            glow(0f, -20f, 17f, accent and 0xaaffffff)
            box(-10f, -31f, 20f, 20f, 2f, accent and 0x49ffffff)
        }
        path(Keys.triangle, if (active) accent else 0xff0d0c14)
        path(Keys.triangle, if (active) accent else 0x5fffffff, .6f)
        box(-4f, -29f, 8f, 1f, 1f, if (active) 0xffffffff else accent)
        c.rotate(90f)
    }
    dot(0f, 0f, 8f, shader = fade(-8f, 16f, 0xff070810, 0xff343444))
    dot(0f, 0f, 8f, 0x2fffffff, .6f)
}

internal fun Circuit.lever(key: Box, name: String, press: Float, accent: Long) = at(key.cx, key.cy, key.h / 48) {
    val menu = name.isEmpty()
    val height = if (menu) 31f else 22f
    val center = if (menu) 0f else -9f
    box(-35f, center - height / 2 - 2, 70f, height + 8, height, 0xff0e0e14)
    box(-35f, center - height / 2 - 2, 70f, height + 8, height, 0x55ffffff, 1.2f)
    val y = center - 1.5f + 4 * press
    box(-31f, y - height / 2, 62f, height, height, shader = fade(y - height / 2, height, 0xff555663, 0xff30313c, 0xff1a1a21))
    box(-31f, y - height / 2, 62f, height, height, if (press > 0) accent else 0x77ffffff, 1.4f)
    if (menu) {
        for (i in -1..1) dot(i * 11f, y, 2.8f, 0xffffffff)
    } else {
        box(-17f, y - 1.4f, 34f, 2.8f, 1.4f, 0xff101115)
        label(name, 0f, 15f, 12f, 0xffefedff)
    }
}

/** ••• as a small round key in the bezel's header, sized like the cast symbol beside it. */
internal fun Circuit.headerMenu(l: PadLayout, pressed: Boolean, accent: Long) =
    // 17dp across in the 24dp header, so it keeps a margin above and below.
    at(l.menu.cx, (l.screen.y + l.bezel.y) / 2, minOf(1f, l.bezel.w / 208f, (l.screen.y - l.bezel.y) / 24f)) {
        val y = if (pressed) .8f else 0f
        dot(0f, 0f, 8.5f, 0xff0e0e14)
        dot(0f, y, 7.3f, shader = fade(-7.3f, 14.6f, 0xff555663, 0xff30313c, 0xff1a1a21))
        dot(0f, y, 7.3f, if (pressed) accent else 0x77ffffff, 1f)
        for (i in -1..1) dot(i * 3.3f, y, 1.05f, 0xffffffff)
    }

/** Draws the PlayStation shapes as lines, since fonts draw these symbols at very different sizes. */
private fun Circuit.symbol(name: String, x: Float, y: Float, color: Long): Boolean {
    when (name) {
        "△" -> at(x, y) { path(Keys.shape, color, 3.4f) }
        "○" -> dot(x, y, 11f, color, 3.4f)
        "✕" -> { line(x - 10, y - 10, x + 10, y + 10, color, 3.4f); line(x - 10, y + 10, x + 10, y - 10, color, 3.4f) }
        "□" -> box(x - 10, y - 10, 20f, 20f, 1.5f, color, 3.4f)
        else -> return false
    }
    return true
}
