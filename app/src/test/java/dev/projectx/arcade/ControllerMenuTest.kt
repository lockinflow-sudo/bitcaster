package dev.projectx.arcade

import android.view.KeyEvent.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerMenuTest {
    // A heading's two seats side by side, then two wide buttons.
    private val buttons = listOf(Box(0f, 0f, 90f, 80f), Box(100f, 0f, 90f, 80f), Box(0f, 90f, 190f, 40f), Box(0f, 135f, 190f, 40f))

    @Test fun movesThroughRowsAndSeats() {
        assertEquals(1, nextButton(buttons, 0, 1, 0))
        assertEquals(0, nextButton(buttons, 1, -1, 0))
        assertEquals(2, nextButton(buttons, 1, 0, 1))
        assertEquals(3, nextButton(buttons, 2, 0, 1))
        assertEquals(2, nextButton(buttons, 3, 0, -1))
    }

    @Test fun staysAtTheEnds() {
        assertEquals(3, nextButton(buttons, 3, 0, 1))
        assertEquals(0, nextButton(buttons, 0, 0, -1))
        assertEquals(2, nextButton(buttons, 2, 1, 0))
    }

    @Test fun selectAndStartOpenTheMenuInEitherOrder() {
        for ((first, second) in listOf(KEYCODE_BUTTON_SELECT to KEYCODE_BUTTON_START, KEYCODE_BUTTON_START to KEYCODE_BUTTON_SELECT)) {
            val combo = MenuCombo()
            assertFalse(combo.down(7, first))
            assertFalse(combo.down(7, KEYCODE_BUTTON_A))
            assertTrue(combo.down(7, second))
            combo.clear()
            assertFalse(combo.down(7, second))
        }
    }

    @Test fun twoControllersOrSeparatePressesDoNot() {
        val combo = MenuCombo()
        assertFalse(combo.down(7, KEYCODE_BUTTON_SELECT))
        assertFalse(combo.down(8, KEYCODE_BUTTON_START))
        combo.clear()
        assertFalse(combo.down(7, KEYCODE_BUTTON_SELECT))
        combo.up(7, KEYCODE_BUTTON_SELECT)
        assertFalse(combo.down(7, KEYCODE_BUTTON_START))
    }

    @Test fun printedAChoosesWhereverItIs() {
        assertEquals(KEYCODE_BUTTON_A, menuKeys(sony = false, learned = false).choose)
        assertEquals(KEYCODE_BUTTON_B, menuKeys(sony = false, learned = true).choose)
        assertEquals(KEYCODE_BUTTON_A, menuKeys(sony = false, learned = true).back)
        assertEquals("Bottom button", menuKeys(sony = false, learned = null).chooseName)
        assertEquals("✕", menuKeys(sony = true, learned = null).chooseName)
    }

    @Test fun tilesFillTheirRowsEvenly() {
        assertEquals(listOf(2, 2, 2), tileRows(6, 2))
        assertEquals(listOf(2, 2, 2, 1), tileRows(7, 2))
        assertEquals(listOf(3, 3), tileRows(6, 4))
        assertEquals(listOf(4), tileRows(4, 4))
        assertEquals(listOf(3, 2), tileRows(5, 4))
        assertEquals(emptyList<Int>(), tileRows(0, 2))
    }

    @Test fun downFromAWideButtonPicksTheLeftOfAPair() {
        val menu = listOf(Box(0f, 0f, 301f, 48f), Box(0f, 53f, 148f, 48f), Box(152f, 53f, 148f, 48f))
        assertEquals(1, nextButton(menu, 0, 0, 1))
        assertEquals(2, nextButton(menu, 1, 1, 0))
        assertEquals(0, nextButton(menu, 2, 0, -1))
    }
}
