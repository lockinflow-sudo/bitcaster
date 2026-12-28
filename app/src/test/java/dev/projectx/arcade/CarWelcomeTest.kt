package dev.projectx.arcade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CarWelcomeTest {
    @Test fun eachVisitGetsAnotherPattern() {
        val random = Random(4)
        var recent = emptyList<Int>()
        val shown = List(600) {
            RimPattern.next(recent, random).also { recent = RimPattern.used(recent, it) }
        }
        shown.zipWithNext { a, b -> assertNotEquals(a, b) }
        // Every pattern has a turn before any comes back.
        for (round in shown.chunked(RimPattern.entries.size)) assertEquals(RimPattern.entries.toSet(), round.toSet())
    }

    @Test fun lightsStayOnTheRim() {
        for (pattern in RimPattern.entries) {
            val runs = pattern.runs(.15f, .35f)
            assertTrue(runs.size >= 4 && runs.size % 2 == 0)
            assertTrue(runs.all { it in 0f..1f })
        }
    }

    @Test fun controlsFitDashboards() {
        // Drawing units: 1280x720, 800x480, 1920x720, 1024x600 and a portrait dashboard.
        for ((w, h) in listOf(711f to 400f, 667f to 400f, 1067f to 400f, 683f to 400f, 400f to 760f)) {
            val window = Box(0f, 0f, w, h)
            val l = carPad(window, window)
            val keys = listOf(l.pad, l.a, l.b, l.select, l.start) + listOfNotNull(l.x, l.y) + l.shoulders
            assertEquals(4, l.shoulders.size)
            for (key in keys) {
                assertTrue("$w x $h $key", key.x >= 0 && key.y >= 0 && key.right <= w && key.bottom <= h)
                assertTrue("$w x $h over the screen: $key", key.right <= l.bezel.x || key.x >= l.bezel.right ||
                    key.y >= l.bezel.bottom || key.bottom <= l.bezel.y)
            }
            for (i in keys.indices) for (j in 0 until i) {
                val a = keys[i]
                val b = keys[j]
                // Face keys are round, so their boxes may touch at the corners.
                if (a.w == a.h && b.w == b.h) continue
                assertTrue("$w x $h $a $b", a.x >= b.right || b.x >= a.right || a.y >= b.bottom || b.y >= a.bottom)
            }
        }
    }
}
