package dev.projectx.arcade

import org.junit.Assert.assertEquals
import org.junit.Test

class CarFrameClockTest {
    @Test fun sixtyTicksPerSecondWithoutRoundingDrift() {
        for (hz in listOf(30f, 59.94f, 60f, 90f, 120f)) {
            val clock = CarFrameClock(hz)
            var now = 12345L
            clock.reset(now)
            repeat(3600) { now = clock.next(now) }
            assertEquals(72345L, now)
        }
    }

    @Test fun fiftyHertzProjectionKeepsItsCadence() {
        val clock = CarFrameClock(50f)
        clock.reset(0)
        assertEquals(20L, clock.next(0))
        assertEquals(40L, clock.next(20))
    }

    @Test fun stallsAndPausesDoNotQueueCatchUpFrames() {
        val clock = CarFrameClock(60f)
        clock.reset(0)
        assertEquals(17L, clock.next(0))
        assertEquals(517L, clock.next(500))
        clock.reset(10001)
        assertEquals(10018L, clock.next(10001))
    }
}
