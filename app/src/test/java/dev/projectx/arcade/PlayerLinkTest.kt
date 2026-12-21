package dev.projectx.arcade

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerLinkTest {
    @Test fun badgeFollowsTheSeatAndClearsOnRemoval() {
        val bonded = listOf("Phone", "Pad")
        assertEquals(2, PlayerLink.number("Phone", bonded, listOf(null, "Phone")))
        assertEquals(1, PlayerLink.number("Phone", bonded, listOf("Phone", "Pad")))
        assertEquals(0, PlayerLink.number("Phone", bonded, listOf(null, "Pad")))
    }

    @Test fun ambiguousOrUnknownNamesNeverGetAPredictedNumber() {
        val seats = listOf("Pad", "Phone")
        assertEquals(0, PlayerLink.number("Phone", listOf("Phone", "Phone"), seats))
        assertEquals(0, PlayerLink.number("Phone", listOf("Phone"), listOf("Phone", "Phone")))
        assertEquals(0, PlayerLink.number(null, listOf(null), listOf(null)))
        assertEquals(0, PlayerLink.number("Phone", emptyList(), seats))
    }
}
