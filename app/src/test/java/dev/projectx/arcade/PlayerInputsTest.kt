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

    @Test fun hostBadgesKeepPlayerNumbersWhenAControllerLeaves() {
        assertTrue(guestBadges(listOf("Solo pad")).isEmpty())
        assertEquals(listOf(Player.P2), guestBadges(listOf(null, "Phone", null, null)))
        assertEquals(listOf(Player.P2, Player.P3, Player.P4),
            guestBadges(listOf("Pad", "Pad", "Phone", "USB")))
        assertEquals(listOf(Player.P2, Player.P4), guestBadges(listOf(null, "Pad", null, "USB")))
        assertTrue(guestBadges(listOf(null, null, null, null)).isEmpty())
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

    @Test fun explicitPortsKeepAndroidButtonMapping() {
        assertEquals(KEYCODE_BUTTON_B, gamepadKey(KEYCODE_BUTTON_A))
        assertEquals(KEYCODE_BUTTON_A, gamepadKey(KEYCODE_BUTTON_B))
        assertEquals(KEYCODE_BUTTON_Y, gamepadKey(KEYCODE_BUTTON_X))
        assertEquals(KEYCODE_DPAD_RIGHT, gamepadKey(KEYCODE_DPAD_RIGHT))
        assertNull(gamepadKey(KEYCODE_VOLUME_DOWN))
    }
}
