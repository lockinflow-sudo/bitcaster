package dev.projectx.arcade

import android.graphics.Bitmap
import android.view.KeyEvent.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.Base64

internal object WifiTicket {
    private const val PREFIX = "bitcaster:pad:1:"
    fun encode(port: Int, invitation: ByteArray) =
        "$PREFIX$port:" + Base64.getEncoder().encodeToString(invitation)

    fun decode(text: String): Pair<Int, ByteArray>? = runCatching {
        require(text.length <= 6000 && text.startsWith(PREFIX))
        val fields = text.removePrefix(PREFIX).split(':', limit = 2)
        val port = fields.first().toInt()
        val bytes = Base64.getDecoder().decode(fields[1])
        require(port in 1..3 && bytes.size in 39..LinkedVideo.MAX_INVITE)
        port to bytes
    }.getOrNull()

    fun bitmap(text: String): Bitmap {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 640, 640)
        val pixels = IntArray(640 * 640) { if (matrix[it % 640, it / 640]) -0x1000000 else -1 }
        return Bitmap.createBitmap(pixels, 640, 640, Bitmap.Config.RGB_565)
    }
}

/** What the host is doing, for a guest's screen. Clocks differ between phones, so a cast is sent as time played. */
internal data class WifiStatus(val phase: Phase, val style: PadStyle, val cast: PlayerLink.Cast? = null) {
    enum class Phase { PLAYING, PAUSED, CHOOSING, WAITING, ENDED }

    fun encode(now: Long): ByteArray = ByteArrayOutputStream().also {
        DataOutputStream(it).apply {
            writeByte(phase.ordinal)
            writeByte(style.ordinal)
            writeBoolean(cast != null)
            if (cast != null) {
                writeLong(now - cast.start)
                writeUTF(cast.title.take(120))
                writeUTF(cast.tv.take(120))
            }
        }
    }.toByteArray()

    companion object {
        fun decode(bytes: ByteArray, now: Long) = DataInputStream(ByteArrayInputStream(bytes)).run {
            val phase = Phase.entries[readUnsignedByte()]
            val style = PadStyle.entries[readUnsignedByte()]
            WifiStatus(phase, style, if (!readBoolean()) null else {
                val start = now - readLong()
                PlayerLink.Cast(readUTF(), readUTF(), start)
            })
        }
    }
}

/** Full state per change. Only game buttons, never arbitrary Android key events. */
internal class WifiPad {
    companion object {
        // The four high bits above the twelve buttons were unused in the first Wi-Fi build.
        fun videoRequest(report: ByteArray): Boolean? = when (report[1].toInt() and 0x30) {
            0x10 -> true
            0x20 -> false
            else -> null
        }
    }

    private val keys = intArrayOf(KEYCODE_BUTTON_A, KEYCODE_BUTTON_B, KEYCODE_BUTTON_X, KEYCODE_BUTTON_Y,
        KEYCODE_BUTTON_L1, KEYCODE_BUTTON_R1, KEYCODE_BUTTON_L2, KEYCODE_BUTTON_R2,
        KEYCODE_BUTTON_SELECT, KEYCODE_BUTTON_START, KEYCODE_BUTTON_THUMBL, KEYCODE_BUTTON_THUMBR)
    private var buttons = 0
    var x = 0
    var y = 0

    fun button(code: Int, down: Boolean) {
        val index = keys.indexOf(code)
        if (index < 0) return
        val mask = 1 shl index
        buttons = if (down) buttons or mask else buttons and mask.inv()
    }

    fun report(s: PlayerLink.Sticks, video: Boolean? = null): ByteArray {
        val request = when (video) {
            true -> 0x10
            false -> 0x20
            null -> 0
        }
        return byteArrayOf(buttons.toByte(), ((buttons shr 8) or request).toByte(),
            x.toByte(), y.toByte(), s.lx.toByte(), s.ly.toByte(), s.rx.toByte(), s.ry.toByte())
    }

    fun apply(bytes: ByteArray, players: PlayerInputs, port: Int, style: PadStyle) {
        for (i in keys.indices) players.key(port, keys[i], bytes[i / 8].toInt() and (1 shl (i % 8)) != 0)
        players.move(port, bytes[2].toInt().coerceIn(-1, 1), bytes[3].toInt().coerceIn(-1, 1))
        fun axis(i: Int) = bytes[i].toInt().coerceIn(-127, 127) / 127f
        if (style.analog) players.stick(port, axis(4), axis(5))
        if (style.twinSticks) players.stick(port, axis(6), axis(7), right = true)
    }
}
