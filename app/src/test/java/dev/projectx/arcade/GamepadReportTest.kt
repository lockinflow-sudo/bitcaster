package dev.projectx.arcade

import android.view.KeyEvent.*
import org.junit.Assert.*
import org.junit.Test

class GamepadReportTest {
    @Test fun hostRecoversNesFaceButtons() {
        val report = GamepadReport()
        report.button(KEYCODE_BUTTON_A, true)
        assertEquals(2, report.bytes()[0].toInt())
        assertEquals(KEYCODE_BUTTON_A, gamepadKey(KEYCODE_BUTTON_B))
        report.button(KEYCODE_BUTTON_B, true)
        report.button(KEYCODE_BUTTON_A, false)
        assertEquals(1, report.bytes()[0].toInt())
        assertEquals(KEYCODE_BUTTON_B, gamepadKey(KEYCODE_BUTTON_A))
    }

    @Test fun hostRecoversFourButtonPads() {
        // HID buttons 4 and 5 reach the host as Android's X and Y, which gamepadKey() swaps.
        val pairs = listOf(KEYCODE_BUTTON_Y to (1 shl 3), KEYCODE_BUTTON_X to (1 shl 4),
            KEYCODE_BUTTON_L1 to (1 shl 6), KEYCODE_BUTTON_R1 to (1 shl 7),
            KEYCODE_BUTTON_L2 to (1 shl 8), KEYCODE_BUTTON_R2 to (1 shl 9))
        val sent = listOf(KEYCODE_BUTTON_X, KEYCODE_BUTTON_Y, KEYCODE_BUTTON_L1, KEYCODE_BUTTON_R1,
            KEYCODE_BUTTON_L2, KEYCODE_BUTTON_R2)
        for ((code, mask) in pairs) {
            val report = GamepadReport()
            report.button(code, true)
            val bytes = report.bytes()
            assertEquals(mask, (bytes[0].toInt() and 0xff) or ((bytes[1].toInt() and 0xff) shl 8))
        }
        assertEquals(KEYCODE_BUTTON_X, gamepadKey(KEYCODE_BUTTON_Y))
        assertEquals(KEYCODE_BUTTON_Y, gamepadKey(KEYCODE_BUTTON_X))
        for (code in sent.drop(2)) assertEquals(code, gamepadKey(code))
    }

    @Test fun chordsDiagonalsAndReleasesAreIndependent() {
        val report = GamepadReport()
        report.move(-1, 1)
        report.button(KEYCODE_BUTTON_SELECT, true)
        report.button(KEYCODE_BUTTON_START, true)
        report.button(KEYCODE_BUTTON_A, true)
        report.button(KEYCODE_BUTTON_B, true)
        val held = report.bytes()
        report.button(KEYCODE_BUTTON_START, false)
        report.move(0, 0)
        assertArrayEquals(byteArrayOf(3, 12, -127, 127), held)
        assertArrayEquals(byteArrayOf(3, 4, 0, 0), report.bytes())
        report.clear()
        assertArrayEquals(ByteArray(4), report.bytes())
    }

    @Test fun noMenuOrSystemKeysGoToHost() {
        val report = GamepadReport()
        report.button(KEYCODE_BACK, true)
        report.button(KEYCODE_BUTTON_MODE, true)
        assertArrayEquals(ByteArray(4), report.bytes())
    }
}
