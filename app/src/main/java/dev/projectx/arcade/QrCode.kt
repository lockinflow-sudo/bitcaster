package dev.projectx.arcade

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.view.View
import kotlin.math.min

/**
 * The QR code for [ShareApp.PAGE], with the BitCaster icon in the middle. The code is always the same, so its squares
 * are stored here. If the page moves, make them again: qrencode -l H -m 0 -t ASCII "address".
 * Level H can still be read with up to 30% missing, which leaves room for the icon.
 */
internal object QrCode {
    const val SIZE = 37
    /** The white border every code needs, in squares. */
    const val QUIET = 4
    /** The icon's space in the middle, in squares. */
    const val GAP = 9

    /** One row each, 37 bits, with the leftmost square highest. */
    private val rows = """
        1fcaba4d7f 1056f00541 1752a3785d 1752911c5d 175e535d5d 10507cc541 1fd555557f 000bbdd300
        04fd14e0be 0f8ae30b6d 11db8c82f1 161bac5628 19543f6269 0e9a941be5 1643c11b4d 053dc2f46b
        0cec40d063 090c046765 1f4a7326a1 0109fb33b8 15f0e28548 19ad07c2ed 086f7cebf3 021d8346e3
        06c36f7048 0aa7574f61 1dc5beead9 040be730da 1fcc53d3f9 0010f83119 1fd68be55d 1058f8c71b
        174f7e93f0 174a4d6c15 175f2e3117 1046d561d8 1fc70af1c9
    """.trim().split(Regex("\\s+")).map { it.toLong(16) }

    fun dark(x: Int, y: Int) = rows[y] shr (SIZE - 1 - x) and 1L == 1L

    fun inGap(x: Int, y: Int): Boolean {
        val middle = (SIZE - GAP) / 2 until (SIZE + GAP) / 2
        return x in middle && y in middle
    }
}

internal class QrView(context: Context) : View(context) {
    private val ink = Paint().apply { color = 0xff100e20.toInt() }
    private val paper = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val icon = context.getDrawable(R.mipmap.ic_launcher) as? AdaptiveIconDrawable
    private val square = Path()

    init { contentDescription = "QR code for the BitCaster page" }

    override fun onDraw(canvas: Canvas) {
        // Whole pixels keep every square the same size and the edges sharp.
        val step = min(width, height) / (QrCode.SIZE + 2 * QrCode.QUIET)
        val side = step * QrCode.SIZE
        val left = (width - side) / 2
        val top = (height - side) / 2
        val quiet = step * QrCode.QUIET
        canvas.drawRoundRect((left - quiet).toFloat(), (top - quiet).toFloat(), (left + side + quiet).toFloat(),
            (top + side + quiet).toFloat(), quiet.toFloat(), quiet.toFloat(), paper)
        for (y in 0 until QrCode.SIZE) for (x in 0 until QrCode.SIZE) {
            if (!QrCode.dark(x, y) || QrCode.inGap(x, y)) continue
            canvas.drawRect((left + x * step).toFloat(), (top + y * step).toFloat(),
                (left + (x + 1) * step).toFloat(), (top + (y + 1) * step).toFloat(), ink)
        }
        val gap = step * QrCode.GAP
        val inset = step / 2
        val start = (side - gap) / 2 + inset
        // Phones cut the icon to their own shape, often a circle. Drawing its layers keeps the rounded square.
        val art = icon ?: return
        val size = gap - 2 * inset
        art.setBounds(0, 0, size, size)
        square.rewind()
        square.addRoundRect(0f, 0f, size.toFloat(), size.toFloat(), size * .23f, size * .23f, Path.Direction.CW)
        canvas.save()
        canvas.translate((left + start).toFloat(), (top + start).toFloat())
        canvas.clipPath(square)
        art.background?.draw(canvas)
        art.foreground?.draw(canvas)
        canvas.restore()
    }
}
