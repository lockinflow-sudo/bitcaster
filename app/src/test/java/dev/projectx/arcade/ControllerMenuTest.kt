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

    @Test fun connectedControllersComeFirst() {
        fun entry(id: String, kind: Kind = Kind.GAMEPAD) = SavedControllers.Entry(id, "Pad $id", kind, 5)
        fun pad(id: String) = PlayerInputs.Pad(1, id, "Pad $id")
        val saved = listOf(entry("a"), entry("b"), entry("c", Kind.PHONE))
        val list = controllerList(saved, listOf(pad("b"), pad("new"), pad("b")), null)
        assertEquals(listOf("b", "new"), list.connected.map { it.descriptor })
        assertEquals(listOf("a", "c"), list.away.map { it.descriptor })
        assertEquals(Kind.PHONE, controllerList(saved, listOf(pad("c")), null).connected.single().kind)
        assertEquals(Kind.PHONE, controllerList(emptyList(), listOf(pad("d")), mapOf("Pad d" to Kind.PHONE)).connected.single().kind)
    }

    @Test fun lobbySeatsControllersLikeANewGame() {
        fun lobby(vararg kinds: Kind, share: Boolean = false) = lobby(Kind.PHONE, share, kinds.mapIndexed { i, kind ->
            PlayerInputs.Pad(i + 1, "d$i", "$kind $i")
        }) { SavedControllers.Entry(it.descriptor, it.name, Kind.valueOf(it.name.substringBefore(' ')), 0) }
        fun Lobby.kinds() = seats.map { it?.kind }
        val pad = Kind.GAMEPAD
        val phone = Kind.PHONE

        assertEquals(listOf(null, null, null, null), lobby().kinds())
        assertEquals("Phone connected", lobby().status)
        assertEquals(listOf(pad, pad, null, null), lobby(pad, pad).kinds())
        // A controller takes over from this phone, unless they share P1.
        assertEquals("2 controllers connected", lobby(pad, pad).status)
        assertEquals(null, lobby(pad).me)
        assertEquals("Phone + 2 controllers", lobby(pad, pad, share = true).status)
        // A friend's phone leaves P1 to this one.
        assertEquals(listOf(null, phone, null, null), lobby(phone).kinds())
        assertEquals("2 phones connected", lobby(phone).status)
        assertEquals("Player 1. Player 2, PHONE 0 connected", lobby(phone).description)
        assertEquals(listOf(pad, phone, pad, null), lobby(phone, pad, pad).kinds())
        assertEquals("Phone + 2 controllers", lobby(phone, pad, pad).status)
        assertEquals("Tablet + 1 controller", lobby(Kind.TABLET, pad).status)
        assertEquals(4, lobby(pad, pad, pad, pad, pad).seats.size)
        assertEquals(0, lobby(pad).guests)
        assertEquals(2, lobby(phone, pad, pad).guests)
        // Seats chosen in the last game show here too.
        val seat = PlayerInputs.Seat("d0", null)
        val moved = lobby(Kind.PHONE, false, listOf(PlayerInputs.Pad(1, "d0", "Pad"), PlayerInputs.Pad(2, "d1", "Pad")),
            PlayerInputs.Plan(listOf(null, PlayerInputs.Seat("d1", null), seat), emptySet())) {
            SavedControllers.Entry(it.descriptor, it.name, pad, 0)
        }
        assertEquals(listOf(null, "d1", "d0", null), moved.seats.map { it?.descriptor })
        assertEquals(phone, moved.me)
    }

    @Test fun everyButtonHasAName() {
        val faces = faceNames(sony = false, learned = null)
        assertEquals("A", buttonName(KEYCODE_BUTTON_A, "KEYCODE_BUTTON_A", 304, faces))
        assertEquals("B", buttonName(KEYCODE_BUTTON_A, "KEYCODE_BUTTON_A", 304, faceNames(sony = false, learned = true)))
        assertEquals("✕", buttonName(KEYCODE_BUTTON_A, "KEYCODE_BUTTON_A", 304, faceNames(sony = true, learned = null)))
        assertEquals("Button 16", buttonName(KEYCODE_BUTTON_16, "KEYCODE_BUTTON_16", 719, faces))
        assertEquals("Snapshot", buttonName(KEYCODE_UNKNOWN, "KEYCODE_UNKNOWN", 319, faces))
        assertTrue(snapshot(KEYCODE_UNKNOWN, 319))
        assertFalse(snapshot(KEYCODE_BUTTON_A, 319))
        assertFalse(snapshot(KEYCODE_UNKNOWN, 0))
        assertEquals("Unnamed button 240", buttonName(KEYCODE_UNKNOWN, "KEYCODE_UNKNOWN", 240, faces))
    }

    @Test fun setupFindsEachButtonByPosition() {
        // Printed like Nintendo's, but sending the letters instead of the positions.
        val swapped = PadSetup(PadLabels.NINTENDO, listOf(KEYCODE_BUTTON_B, KEYCODE_BUTTON_A, KEYCODE_BUTTON_Y, KEYCODE_BUTTON_X))
        assertEquals(KEYCODE_BUTTON_B, swapped.position(KEYCODE_BUTTON_A))
        assertEquals(KEYCODE_BUTTON_Y, swapped.position(KEYCODE_BUTTON_X))
        assertEquals(KEYCODE_BUTTON_L1, swapped.position(KEYCODE_BUTTON_L1))
        assertEquals(KEYCODE_BUTTON_A, swapped.menuKeys.choose)
        assertEquals("A", swapped.menuKeys.chooseName)
        val usual = PadSetup(PadLabels.NINTENDO, PadSetup.POSITIONS)
        assertEquals(KEYCODE_BUTTON_B, usual.menuKeys.choose)
        assertEquals(KEYCODE_BUTTON_A, usual.position(KEYCODE_BUTTON_A))
        assertEquals("✕", PadSetup(PadLabels.PLAYSTATION, PadSetup.POSITIONS).menuKeys.chooseName)
        assertEquals("ZR", buttonName(KEYCODE_BUTTON_R2, "KEYCODE_BUTTON_R2", 313, PadLabels.NINTENDO.faces, nintendo = true))
    }

    @Test fun printedButtonsReachTheConsole() {
        // By position: bottom, right, left, top. A console's own button there has the SNES name.
        val console = listOf(KEYCODE_BUTTON_B, KEYCODE_BUTTON_A, KEYCODE_BUTTON_Y, KEYCODE_BUTTON_X)
        val names = PadLabels.NINTENDO.faces.map { "KEYCODE_BUTTON_$it" }
        assertEquals(names, listOf("B", "A", "Y", "X").map { "KEYCODE_BUTTON_$it" })
        val sent = listOf(PadSetup.POSITIONS, console, listOf(KEYCODE_BUTTON_2, KEYCODE_BUTTON_3, KEYCODE_BUTTON_1, KEYCODE_BUTTON_4))
        for (codes in sent) for (labels in PadLabels.entries)
            assertEquals(console, codes.map { gamepadKey(PadSetup(labels, codes).position(it)) })
    }

    @Test fun setupIsKeptAndDamageIgnored() {
        val setup = PadSetup(PadLabels.NINTENDO, listOf(KEYCODE_BUTTON_2, KEYCODE_BUTTON_1, KEYCODE_BUTTON_4, KEYCODE_BUTTON_3))
        assertEquals(setup, PadSetup.read(setup.save()))
        for (bad in listOf(null, "", "asked", "XBOX", "XBOX,96,97,99", "XBOX,96,96,99,100", "OTHER,96,97,99,100"))
            assertEquals(null, PadSetup.read(bad))
        for (labels in PadLabels.entries) assertEquals(listOf(0, 1, 2, 3), labels.order.sorted())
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
