package dev.projectx.arcade

import android.view.KeyEvent.*

/** Standard Bluetooth HID gamepad. Report ID is supplied separately to Android. */
internal class GamepadReport {
    companion object {
        const val ID = 1
        val descriptor = intArrayOf(
            0x05, 1, 0x09, 5, 0xA1, 1, 0x85, ID,   // Generic Desktop, Game Pad, Application
            0x05, 9, 0x19, 1, 0x29, 12,             // Button usages 1 through 12
            0x15, 0, 0x25, 1, 0x75, 1, 0x95, 12, 0x81, 2,
            0x95, 4, 0x81, 3,                       // Four padding bits
            0x05, 1, 0x09, 0x30, 0x09, 0x31,       // X and Y, absolute signed bytes
            0x15, 0x81, 0x25, 127, 0x75, 8, 0x95, 2, 0x81, 2, 0xC0
        ).let { values -> ByteArray(values.size) { values[it].toByte() } }
    }

    private var buttons = 0
    private var x = 0
    private var y = 0

    fun move(dx: Int, dy: Int) {
        x = dx.coerceIn(-1, 1) * 127
        y = dy.coerceIn(-1, 1) * 127
    }

    fun button(code: Int, down: Boolean) {
        // Bit i is HID button i + 1, which Android reads as BTN_SOUTH, EAST, C, X, Y, Z, L1, R1, L2, R2,
        // SELECT, START. The host's gamepadKey() swaps A↔B and X↔Y, so send the RetroPad's east A
        // as Android's B, its north X as Android's Y and its west Y as Android's X.
        val mask = when (code) {
            KEYCODE_BUTTON_A -> 2
            KEYCODE_BUTTON_B -> 1
            KEYCODE_BUTTON_X -> 1 shl 4
            KEYCODE_BUTTON_Y -> 1 shl 3
            KEYCODE_BUTTON_L1 -> 1 shl 6
            KEYCODE_BUTTON_R1 -> 1 shl 7
            KEYCODE_BUTTON_L2 -> 1 shl 8
            KEYCODE_BUTTON_R2 -> 1 shl 9
            KEYCODE_BUTTON_SELECT -> 1 shl 10
            KEYCODE_BUTTON_START -> 1 shl 11
            else -> return
        }
        buttons = if (down) buttons or mask else buttons and mask.inv()
    }

    fun bytes() = byteArrayOf(buttons.toByte(), (buttons shr 8).toByte(), x.toByte(), y.toByte())

    fun clear() {
        buttons = 0
        move(0, 0)
    }
}
