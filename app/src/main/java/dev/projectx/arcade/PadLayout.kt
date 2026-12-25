package dev.projectx.arcade

import kotlin.math.max
import kotlin.math.min

/** All measurements, including insets, are in dp. */
data class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right get() = x + w
    val bottom get() = y + h
    val cx get() = x + w / 2
    val cy get() = y + h / 2
    fun contains(px: Float, py: Float) = px in x..right && py in y..bottom
}

/** Which buttons the touch pad has. The face buttons sit where the RetroPad's A, B, X and Y do. */
enum class PadStyle(
    /** Face labels in the order north, east, south, west. */
    val faces: List<String>,
    /** Shoulder labels: left, right, then the second pair. */
    val shoulders: List<String>,
) {
    TWO(listOf("", "A", "B", ""), emptyList()),
    SNES(listOf("X", "A", "B", "Y"), listOf("L", "R")),
    /** The labels name shapes that are drawn, not written. */
    PLAYSTATION(listOf("△", "○", "✕", "□"), listOf("L1", "R1", "L2", "R2")),
    PSP(PLAYSTATION.faces, SNES.shoulders),
    PS2(PLAYSTATION.faces, PLAYSTATION.shoulders),
    // Linked Play sends the ordinal to the guest phone, so new styles go last.
    GBA(listOf("", "A", "B", ""), listOf("L", "R"));

    val analog get() = this == PSP || twinSticks

    /** Two sticks, like a DualShock. Games that don't read them ignore them. */
    val twinSticks get() = this == PLAYSTATION || this == PS2

    /** Four face buttons in a diamond. Otherwise A and B on a slope. */
    val diamond get() = faces[0].isNotEmpty()
}

data class PadLayout(
    val wide: Boolean, val screen: Box, val bezel: Box, val pad: Box, val b: Box,
    val a: Box, val select: Box, val start: Box, val menu: Box,
    /** North and west face buttons, on four-button pads only. */
    val x: Box? = null, val y: Box? = null,
    /** L, R, then L2, R2. */
    val shoulders: List<Box> = emptyList(),
    val stick: Box? = null, val rightStick: Box? = null,
    /** ••• is a small round key in the bezel's header, left of the cast key, instead of a lever. */
    val headerMenu: Boolean = false,
) {
    val controls = listOf(pad, b, a, select, start, menu) + listOfNotNull(x, y, stick, rightStick) + shoulders

    // On narrow bezels share the right half between ••• and Cast.
    val castWidth get() = min(50f, bezel.w * (50f / 168f))

    /** Covers the host badges up to the centre logo, extending above the rim for easier taps. */
    fun playerArea(guests: Int): Box {
        val width = min(56f + 27f * guests, bezel.w * .43f)
        return Box(bezel.x, screen.y - 48f, width, 48f)
    }

    companion object {
        /**
         * safe is the window minus the stable system bars, navigation gestures and cutouts.
         * aspect is the game picture's width / height. top is the first row the bezel may use (clear of the screws).
         * window is the whole window: in landscape the screen isn't touched, so it may use the height the hidden
         * status bar and gesture bar keep free, inside the shell's rim.
         *
         * Portrait: the screen spans the width at the game's own shape. The d-pad and A/B share one row with
         * SELECT and START just below, each lever under its own control; that group is centred in the
         * height left under the screen. Landscape: the screen fills the height in the middle of the window, and
         * the two columns mirror each other (SELECT under the d-pad, START under A/B).
         * A camera cutout on one side is matched on the other, so nothing sits off centre.
         */
        fun fit(
            safe: Box, aspect: Float = 4f / 3, top: Float = 0f, window: Box? = null, buttonRise: Float = 0f,
            style: PadStyle = PadStyle.TWO,
        ): PadLayout {
            val wide = safe.w > safe.h
            val x = safe.x + 16f
            val y = safe.y + 16f
            val w = (safe.w - 32f).coerceAtLeast(1f)
            val h = (safe.h - 32f).coerceAtLeast(1f)
            val full = window ?: safe
            // Landscape: how far in from both window edges the control columns start.
            val roomy = full.h >= 540f
            val cutout = max(safe.x - full.x, full.right - safe.right)
            val outer = max(16f, cutout + if (roomy) 6 else 0)
            // Only scale below phone-size windows, e.g. split screen.
            val s = minOf(1f, if (wide) (full.w - 2 * outer) / 480 else w / 288, h / (if (wide) 258 else 460))
                .coerceAtLeast(.01f)
            val head = 24 * s
            val foot = 10 * s
            val lip = 6 * s
            val leverW = 78 * s
            val leverH = 48 * s
            fun centered(cx: Float, cy: Float, width: Float, height: Float) =
                Box(cx - width / 2, cy - height / 2, width, height)
            /** The largest A/B pair (key size, gap) that fits [room] across, next to a d-pad of size [d]. */
            fun keys(room: Float, d: Float): Pair<Float, Float> {
                val key = minOf(84 * s, (room - 2 * s) / 2, (d - 2 * s) / 2)
                return key to minOf(20 * s, room - 2 * key, d - 2 * key).coerceAtLeast(0f)
            }
            /**
             * Four keys that fit a square of [size]: north, east, south, west. Neighbours sit close enough that
             * their rings (7dp around each key) just touch, so the keys are as large as the square allows and a
             * thumb between two presses both.
             */
            fun diamond(cx: Float, cy: Float, size: Float): List<Box> {
                val compact = style.twinSticks && size < 136 * s
                // A short phone keeps some of the gap and gives up a little key size for it.
                val gap = if (compact) 8 * s else 14 * s
                val key = minOf(72 * s, (size - gap * 1.4142f) / 2.4142f)
                val off = (key + gap) / 1.4142f
                return listOf(centered(cx, cy - off, key, key), centered(cx + off, cy, key, key),
                    centered(cx, cy + off, key, key), centered(cx - off, cy, key, key))
            }
            /** One shoulder key, or the first and second pair side by side with the first nearer the middle. */
            fun shoulders(cx: Float, cy: Float, room: Float, inward: Int): List<Box> {
                if (style.shoulders.size == 2) return listOf(centered(cx, cy, min(leverW, room), leverH))
                val width = minOf(72 * s, (room - 8 * s) / 2)
                val step = width / 2 + 4 * s
                return listOf(centered(cx + inward * step, cy, width, leverH), centered(cx - inward * step, cy, width, leverH))
            }
            /** Left and right shoulder rows in the order L, R, L2, R2. */
            fun pairs(left: List<Box>, right: List<Box>) = left.indices.flatMap { listOf(left[it], right[it]) }

            /**
             * All pads put ••• in the bezel's header, just left of the cast key's tap area. In portrait a
             * tiny split screen window may squeeze controls up into the header; then ••• stays where it was.
             * Landscape always has room: its controls sit beside the bezel.
             */
            fun PadLayout.menuInHeader(): PadLayout {
                val width = min(34f, bezel.w / 2 - castWidth)
                val key = Box(bezel.right - castWidth - width, bezel.y - 10, width, screen.y - bezel.y + 10)
                val clear = wide || (controls - menu).none {
                    it.x < key.right && key.x < it.right && it.y < key.bottom && key.y < it.bottom
                }
                return if (clear) copy(headerMenu = true, menu = key) else this
            }

            // PSP keeps both system keys under the face buttons, START then SELECT.
            fun pspButtons(cx: Float, cy: Float, width: Float, height: Float): Pair<Box, Box> {
                val keyW = min(width, safe.right - 16f - cx - 4 * s)
                val shift = keyW / 2 + 4 * s
                return centered(cx - shift, cy, keyW, height) to centered(cx + shift, cy, keyW, height)
            }

            fun PadLayout.portraitSticks(space: Float): PadLayout {
                if (!style.analog) return this
                val diameter = minOf(62 * s, space * .34f, max(48 * s, space - 158 * s))
                val size = min(pad.w, space - diameter - 8 * s)
                val cy = pad.cy - (diameter + 8 * s) / 2
                val stickY = cy + (size + diameter) / 2 + 8 * s
                val left = copy(pad = centered(pad.cx, cy, size, size),
                    stick = centered(pad.cx, stickY, diameter, diameter))
                if (style == PadStyle.PSP) {
                    val (startKey, selectKey) = pspButtons(b.cx, start.cy, 58 * s, 40 * s)
                    return left.copy(start = startKey, select = selectKey)
                }
                val (north, east, south, west) = diamond(b.cx, cy, size)
                return left.copy(x = north, a = east, b = south, y = west,
                    rightStick = centered(b.cx, stickY, diameter, diameter))
            }

            if (wide) {
                val header = Box(0f, 0f, 0f, 0f)
                val tall = h - 2 * (leverH + 10 * s)
                // The screen comes first: the columns give up size, down to a 150dp d-pad, to keep its shape.
                // Each column keeps 16dp around its controls so their rings clear the bezel and the rim. A tablet
                // has height to spare but not width, so there it keeps 10dp and the picture gets the rest.
                val margin = (if (roomy) 20 else 32) * s
                // The d-pad gets a little extra, unless a deep cutout already takes from the picture.
                val column = (150 + (48 - outer).coerceIn(0f, 4f)) * s + margin
                val frameTop = if (window != null) min(y, window.y + 14f) else y
                val frameH = (if (window != null) max(y + h, window.bottom - 14f) else y + h) - frameTop
                val screenH = frameH - head - foot
                // Anchor the PSP stick to the PS2 layout even when a wide window fits more PSP picture.
                val maxW = full.w - 2 * (outer + column) - 2 * lip
                val referenceW = min(screenH * Console.PS2.aspect, maxW).coerceAtLeast(1f)
                val stickSide = (full.w - (referenceW + 2 * lip)) / 2 - outer
                val top = y + leverH + 8 * s
                val room = (y + h - top).coerceAtLeast(1f)
                val diameter = minOf(92 * s, stickSide * .46f, room * .32f)
                val inward = min(52 * s, stickSide / 2 - diameter / 2 - 10 * s).coerceAtLeast(0f)
                val stickX = full.x + outer + stickSide / 2 + inward
                val limit = if (style == PadStyle.PSP)
                    min(maxW, 2 * (full.cx - stickX - diameter / 2 - 10 * s - lip)) else maxW
                val screenW = min(screenH * aspect, limit).coerceAtLeast(1f)
                val frameW = screenW + 2 * lip
                val bezel = Box(full.cx - frameW / 2, frameTop, frameW, frameH)
                val screen = Box(bezel.x + lip, bezel.y + head, screenW, screenH)
                val side = (full.w - frameW) / 2 - outer
                val left = full.x + outer + side / 2
                val right = full.right - outer - side / 2
                val d = minOf(186 * s, tall, side - margin)
                val (key, gap) = keys(side - margin, d)
                val cy = y + h / 2
                val offset = (key + gap) / 2
                val pad = centered(left, cy, d, d)
                val a = centered(right + offset, cy - key * buttonRise, key, key)
                val b = centered(right - offset, cy + key * buttonRise, key, key)
                if (style.analog) {
                    val size = minOf(150 * s, stickSide - margin, room - diameter - 16 * s).coerceAtLeast(1f)
                    val groupTop = top + (room - size - 16 * s - diameter).coerceAtLeast(0f) / 2
                    val keysY = groupTop + size / 2
                    val stickY = groupTop + size + 16 * s + diameter / 2
                    val stick = centered(stickX, stickY, diameter, diameter)
                    val dpad = centered(left, keysY, size, size)
                    if (style == PadStyle.PSP) {
                        val (north, east, south, west) = diamond(right, cy, d)
                        val (start, select) = pspButtons(right, y + h - leverH / 2, leverW, leverH)
                        return PadLayout(true, screen, bezel, dpad, south, east, select, start, header,
                            north, west, pairs(shoulders(left, y + leverH / 2, d, 1),
                                shoulders(right, y + leverH / 2, d, -1)), stick = stick).menuInHeader()
                    }
                    val smallW = 58 * s
                    val smallH = 40 * s
                    // Out to the corners, but 16dp clear of the safe area on both sides so they stay mirrored.
                    val corner = minOf(56 * s, side / 2 - smallW / 2, left - safe.x - 16f - smallW / 2,
                        safe.right - 16f - right - smallW / 2).coerceAtLeast(0f)
                    val row = y + h - smallH / 2
                    val (north, east, south, west) = diamond(right, keysY, size)
                    return PadLayout(true, screen, bezel, dpad, south, east,
                        centered(left - corner, row, smallW, smallH), centered(right + corner, row, smallW, smallH),
                        menu = header, x = north, y = west,
                        shoulders = pairs(shoulders(left, y + leverH / 2, side - margin, 1),
                            shoulders(right, y + leverH / 2, side - margin, -1)),
                        stick = stick,
                        rightStick = centered(right - inward, stickY, diameter, diameter)).menuInHeader()
                }
                if (style.shoulders.isNotEmpty()) {
                    val faces = if (style.diamond) diamond(right, cy, d) else null
                    val row = y + h - leverH / 2
                    val shift = 43 * s
                    return PadLayout(true, screen, bezel, pad, faces?.get(2) ?: b, faces?.get(1) ?: a,
                        centered(left + shift, row, leverW, leverH), centered(right - shift, row, leverW, leverH),
                        header, faces?.get(0), faces?.get(3),
                        pairs(shoulders(left, y + leverH / 2, d, 1), shoulders(right, y + leverH / 2, d, -1))).menuInHeader()
                }
                val select = centered(left, y + h - leverH / 2, leverW, leverH)
                val start = centered(right, y + h - leverH / 2, leverW, leverH)
                return PadLayout(true, screen, bezel, pad, b, a, select, start, header).menuInHeader()
            }

            // Outer margin keeps the key rings off the shell's rim; the middle gap keeps B off the d-pad ring.
            val d = minOf(176 * s, max(150 * s, (w - 56 * s) * .5f))
            val key = minOf(80 * s, max(64 * s, (w - 68 * s - d) / 2), (d - 2 * s) / 2)
            // A and B sit on a slope like the Game Boy's, which already spaces them apart.
            val gap = minOf(4 * s, w - d - 2 * key - 1).coerceAtLeast(0f)
            // A four-button pad is only a fallback in portrait, e.g. in split screen.
            val bank = if (style.diamond) min(d, w - d - 8 * s).coerceAtLeast(1f) else 2 * key + gap
            val free = (w - d - bank).coerceAtLeast(0f)
            val inset = min(free * .3f, max(14 * s, free * .2f))
            val padX = x + inset + d / 2
            val bankX = x + w - inset - bank / 2
            val row = if (style.diamond) d else max(d, key * 1.64f)
            val lift = if (style.shoulders.isNotEmpty()) leverH + 12 * s else 0f
            // The d-pad row and the levers under it form one group, like the controls on a handheld.
            val group = lift + row + 28 * s + leverH

            // The bezel sits just inside the shell's inner rim.
            val edge = max(11 * s, 8 - 5 * s)
            val frameW = safe.w - 2 * edge
            val screenW = frameW - 2 * 5 * s
            // Clear of the screws, even on a phone with square corners and no status bar inset.
            val bezelY = maxOf(safe.y + 8 * s, top)
            val room = y + h - group - 14 * s - bezelY
            val screenH = min(screenW / aspect, room - head - foot).coerceAtLeast(1f)
            val bezel = Box(safe.x + edge, bezelY, frameW, screenH + head + foot)
            val screen = Box(bezel.x + 5 * s, bezel.y + head, screenW, screenH)
            // Centre the group in what is left, a little low so thumbs rest naturally.
            val controlsTop = if (style == PadStyle.PSP) {
                val ps2Height = min(screenW / Console.PS2.aspect, room - head - foot).coerceAtLeast(1f)
                bezelY + (ps2Height + head + foot)
            } else bezel.bottom
            val spare = (y + h - controlsTop - group).coerceAtLeast(14 * s)
            val cy = controlsTop + spare * .7f + lift + row / 2
            val leverY = cy + row / 2 + 28 * s + leverH / 2
            val menu = centered(safe.cx, leverY, 76 * s, leverH)
            val select = centered(min(padX, menu.x - 8 * s - leverW / 2), leverY, leverW, leverH)
            val start = centered(max(bankX, menu.right + 8 * s + leverW / 2), leverY, leverW, leverH)
            val offset = (key + gap) / 2
            val pad = centered(padX, cy, d, d)
            val a = centered(bankX + offset, cy - key * buttonRise, key, key)
            val b = centered(bankX - offset, cy + key * buttonRise, key, key)
            if (style.shoulders.isNotEmpty()) {
                val faces = if (style.diamond) diamond(bankX, cy, bank) else null
                val shoulderY = cy - row / 2 - 12 * s - leverH / 2
                return PadLayout(false, screen, bezel, pad, faces?.get(2) ?: b, faces?.get(1) ?: a, select, start, menu,
                    faces?.get(0), faces?.get(3), pairs(shoulders(padX, shoulderY, d, 1), shoulders(bankX, shoulderY, bank, -1))).portraitSticks(d).menuInHeader()
            }
            return PadLayout(false, screen, bezel, pad, b, a, select, start, menu).menuInHeader()
        }
    }
}
