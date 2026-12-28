package dev.projectx.arcade

import android.view.KeyEvent.*
import org.junit.Assert.*
import org.junit.Test

class PlayerInputsTest {
    private val log = mutableListOf<String>()
    private fun inputs(count: Int) = PlayerInputs(count,
        { p, key, down -> log.add("$p key $key $down") },
        { p, x, y -> log.add("$p move $x $y") })
    private val pads = (1..9).map { PlayerInputs.Pad(it, "pad$it", "Same model") }

    @Test fun analogTouchOverridesPhysicalStickAndDisconnectCentersIt() {
        val players = PlayerInputs(1, { _, _, _ -> }, { _, _, _ -> }) { _, x, y, _ -> log.add("$x $y") }
        players.assign(0, pads.first())
        players.stick(0, .5f, 0f)
        players.stick(0, 0f, -1f, touch = true)
        players.stick(0, 0f, 0f, touch = true)
        players.update(emptyList())
        assertEquals(listOf("0.5 0.0", "0.0 -1.0", "0.5 0.0", "0.0 0.0"), log)
    }

    @Test fun secondPlayersSticksGoToTheirPortAndCenterWhenTheyLeave() {
        val players = PlayerInputs(2, { _, _, _ -> }, { _, _, _ -> }) { p, x, _, right -> log.add("$p $right $x") }
        players.assign(0, pads[0])
        players.assign(1, pads[1])
        players.stick(1, .5f, 0f)
        players.stick(1, -.25f, 0f, right = true)
        // The phone's touch sticks are P1's only.
        players.stick(0, 1f, 0f, touch = true)
        players.update(listOf(pads[0]))
        assertEquals(listOf("1 false 0.5", "1 true -0.25", "0 false 1.0", "1 false 0.0", "1 true 0.0"), log)
    }

    @Test fun chosenSeatsCarryOverToTheNextGame() {
        val players = inputs(4)
        players.update(pads.take(2))
        players.place(2, pads[0])
        val plan = players.plan(4, null)
        // The next game seats them the same way, even with new IDs, and leaves P1 to the phone.
        val next = inputs(4)
        next.follow(plan, next.ports)
        next.update(pads.take(2).map { it.copy(id = it.id + 20) })
        assertEquals(listOf(null, "pad2", "pad1", null), next.ports.map { next.pad(it)?.descriptor })
        // A game with two seats has no P3, so that controller takes an open one.
        val two = inputs(2)
        two.follow(plan, two.ports)
        two.update(pads.take(2))
        assertEquals(listOf("pad1", "pad2"), two.ports.map { two.pad(it)?.descriptor })
        // Its seat in bigger games is kept, unless a change here gives it another.
        two.remove(1)
        assertEquals(listOf("pad1", null, null, null), two.plan(2, plan).seats.map { it?.descriptor })
        two.remove(0)
        assertEquals(PlayerInputs.Plan(listOf(null, null, null, null), setOf("pad1", "pad2")), two.plan(2, plan))
        val other = inputs(2)
        other.hold(1, "pad5", "Saved pad")
        assertEquals(listOf(null, "pad5", "pad1", null), other.plan(2, plan).seats.map { it?.descriptor })
        // Going from two players to four gives it back.
        val grown = inputs(4)
        grown.follow(plan, 0..1)
        grown.update(pads.take(2))
        assertEquals(0, grown.port(1))
        grown.rejoin(plan, 2..3)
        assertEquals(listOf(null, "pad2", "pad1", null), grown.ports.map { grown.pad(it)?.descriptor })
    }

    @Test fun aControllerTakenOutStaysOutOfTheNextGame() {
        val players = inputs(2)
        players.update(pads.take(1))
        players.remove(0)
        val next = inputs(2)
        next.follow(players.plan(2, null), next.ports)
        next.update(pads.take(2))
        assertEquals(-1, next.port(1))
        assertEquals(0, next.port(2))
    }

    @Test fun capacityIsSeparateFromTheNativePortLimit() {
        for (count in listOf(1, 2, 4, 8)) {
            val players = inputs(count)
            players.update(pads)
            for (p in 0 until count) assertEquals(p, players.port(p + 1))
            assertEquals(-1, players.port(count + 1))
        }
        assertThrows(IllegalArgumentException::class.java) { inputs(9) }
    }

    @Test fun multiplayerFillsGuestSeatsWithoutMovingLivePads() {
        val players = inputs(4)
        players.update(pads.take(1), 1..1)
        assertNull(players.pad(0))
        assertEquals(1, players.port(1))
        players.update(pads.take(3), 1..3)
        assertEquals(2, players.port(2))
        assertEquals(3, players.port(3))
        players.update(pads.take(3))
        assertNull(players.pad(0))
    }

    @Test fun multiplayerKeepsAnExistingSoloPadAndRespectsManualSwaps() {
        val players = inputs(4)
        players.update(pads.take(1))
        players.update(pads.take(2), 1..1)
        assertEquals(0, players.port(1))
        assertEquals(1, players.port(2))
        players.assign(0, pads[1])
        players.update(emptyList())
        players.update(pads.take(2), 1..1)
        assertEquals(0, players.port(2))
        assertEquals(1, players.port(1))
    }

    @Test fun movingTheOnlyGamepadToP2SurvivesReconnectionAndCasting() {
        val players = inputs(4)
        players.update(pads.take(1))
        players.assign(1, pads.first())
        players.update(emptyList())
        val reconnected = pads.first().copy(id = 42)
        players.update(listOf(reconnected))
        assertEquals(1, players.port(42))
        val recreated = inputs(4)
        for (p in players.ports) recreated.remember(p, players.descriptor(p))
        recreated.update(listOf(pads[1], reconnected))
        assertEquals(1, recreated.port(42))
        assertEquals(0, recreated.port(2))
    }

    @Test fun disconnectOnlyReleasesTheMissingPadEvenWithMatchingDescriptors() {
        val players = inputs(4)
        val identical = pads[0].copy(id = 10)
        players.update(listOf(pads[0], identical))
        players.key(0, 9, true)
        players.move(0, -1, 0)
        players.key(1, 9, true)
        log.clear()
        players.update(listOf(identical))
        assertEquals(listOf("0 key 9 false", "0 move 0 0"), log)
        assertEquals(1, players.port(10))
        players.clear()
        assertEquals("1 key 9 false", log.last())
    }

    @Test fun swapsReleaseBothPortsAndIgnoreRepeatEvents() {
        val players = inputs(4)
        players.update(pads.take(4))
        players.key(2, 3, true)
        assertFalse(players.key(2, 3, true))
        players.move(3, 0, 1)
        log.clear()
        players.assign(3, pads[2])
        assertEquals(listOf("3 move 0 0", "2 key 3 false"), log)
        assertEquals(2, players.port(4))
        assertEquals(3, players.port(3))
    }

    @Test fun releasingOneP1SourceKeepsTheOtherHeld() {
        val players = inputs(1)
        players.key(0, 7, true)
        players.key(0, 7, true, touch = true)
        players.key(0, 7, false)
        assertEquals(listOf("0 key 7 true"), log)
        players.move(0, 1, 0)
        players.move(0, -1, 0, touch = true)
        players.move(0, 0, 0, touch = true)
        assertEquals("0 move 1 0", log.last())
        players.clear()
        assertEquals(listOf("0 key 7 false", "0 move 0 0"), log.takeLast(2))
    }

    @Test fun aControllerInP1TakesOverUntilItTurnsOff() {
        val players = inputs(2)
        assertFalse(players.deviceOff(share = false))
        players.update(pads.take(1))
        assertTrue(players.deviceOff(share = false))
        assertFalse(players.deviceOff(share = true))
        players.update(emptyList())
        assertFalse(players.deviceOff(share = false))
        // It takes over again when it comes back.
        players.update(pads.take(1))
        assertTrue(players.deviceOff(share = false))
        // A controller in P2 leaves P1 to the touchscreen.
        players.place(1, pads[0])
        assertFalse(players.deviceOff(share = false))
    }

    @Test fun aNewDeviceTakesTheSeatThatWasTapped() {
        val players = inputs(4)
        players.update(pads.take(1))
        assertEquals(0, players.port(1))
        assertTrue(players.update(pads.take(2), expected = 0))
        assertEquals(0, players.port(2))
        // The pushed-out pad stays connected but isn't seated again on its own.
        assertEquals(-1, players.port(1))
        assertFalse(players.update(pads.take(3)))
        assertEquals(-1, players.port(1))
        assertEquals(1, players.port(3))
    }

    @Test fun phonesFillGuestSeatsAndGamepadsJoinP1() {
        val players = inputs(2)
        val phone = pads[1].copy(name = "Sam’s Phone")
        players.update(listOf(phone), 1..1) { it.name == "Sam’s Phone" }
        assertNull(players.pad(0))
        assertEquals(1, players.port(phone.id))
        players.update(listOf(phone, pads[0]), 1..1) { it.name == "Sam’s Phone" }
        assertEquals(0, players.port(pads[0].id))
    }

    @Test fun removedPadsStayOutUntilChosenAgain() {
        val players = inputs(2)
        players.update(pads.take(1))
        players.remove(0)
        assertNull(players.pad(0))
        assertNull(players.name(0))
        players.update(emptyList())
        players.update(pads.take(1))
        assertEquals(-1, players.port(1))
        assertTrue(players.isBenched("pad1"))
        players.place(1, pads[0])
        assertFalse(players.isBenched("pad1"))
        assertEquals(1, players.port(1))
    }

    @Test fun aSeatCanWaitForASavedControllerToTurnOn() {
        val players = inputs(2)
        players.hold(1, "pad5", "Saved pad")
        assertTrue(players.waiting(1))
        assertEquals("Saved pad", players.name(1))
        players.update(pads.take(1))
        assertEquals(0, players.port(1))
        players.update(listOf(pads[0], pads[4]))
        assertEquals(1, players.port(5))
        assertFalse(players.waiting(1))
        // Turned off again, it keeps its seat and name.
        players.update(pads.take(1))
        assertTrue(players.waiting(1))
        assertEquals("Same model", players.name(1))
    }

    @Test fun aHeldSeatIsntGivenToAnotherDevice() {
        val players = inputs(2)
        players.hold(1, "pad5", "Saved pad")
        val phone = pads[1].copy(name = "Sam’s Phone")
        players.update(listOf(phone), 1..1) { it.name == "Sam’s Phone" }
        assertEquals(0, players.port(phone.id))
        assertTrue(players.waiting(1))
        assertEquals("pad5", players.descriptor(1))
    }

    @Test fun removingAWaitingSeatKeepsItsControllerOut() {
        val players = inputs(2)
        players.hold(1, "pad5", "Saved pad")
        players.remove(1)
        assertTrue(players.isBenched("pad5"))
        players.update(listOf(pads[4]))
        assertEquals(-1, players.port(pads[4].id))
    }

    @Test fun pairingOnlyListsLikelyControllers() {
        for (name in listOf("Xbox Wireless Controller", "8BitDo SN30 Pro", "Wireless Controller", "DualSense",
                "Joy-Con (L)", "Pro Controller", "GameSir T4", "BitCaster Pad", "SHIELD Controller"))
            assertTrue(name, CONTROLLER_NAMES.matcher(name).find())
        for (name in listOf("ihoment_H5082_F911", "25:2B:25:AC:29:C3", "JBL Flip 5", "Galaxy Buds", "Living Room TV",
                "Padma’s Phone", "Smart Switch"))
            assertFalse(name, CONTROLLER_NAMES.matcher(name).find())
    }

    @Test fun explicitPortsKeepAndroidButtonMapping() {
        assertEquals(KEYCODE_BUTTON_B, gamepadKey(KEYCODE_BUTTON_A))
        assertEquals(KEYCODE_BUTTON_A, gamepadKey(KEYCODE_BUTTON_B))
        assertEquals(KEYCODE_BUTTON_Y, gamepadKey(KEYCODE_BUTTON_X))
        assertEquals(KEYCODE_DPAD_RIGHT, gamepadKey(KEYCODE_DPAD_RIGHT))
        assertNull(gamepadKey(KEYCODE_VOLUME_DOWN))
    }
}
