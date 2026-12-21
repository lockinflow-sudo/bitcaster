package dev.projectx.arcade

import org.junit.Assert.*
import org.junit.Test

class StreamPacingTest {
    @Test fun isolatedStallsDoNotSlowTheStream() {
        val pacing = StreamPacing()
        repeat(90) { pacing.record(12000, if (it % 30 == 0) 80 else 2) }
        assertEquals(17, pacing.interval)
        assertEquals(88, pacing.quality)
    }

    @Test fun sustainedPressureReducesQualityBeforeFrameRateAndRecoversGradually() {
        val pacing = StreamPacing()
        repeat(30) { pacing.record(40000, 1) }
        assertEquals(76, pacing.quality)
        assertEquals(17, pacing.interval)
        repeat(60) { pacing.record(10000, 60) }
        assertEquals(33, pacing.interval)
        repeat(180) { pacing.record(9000, 1) }
        assertEquals(25, pacing.interval)
        repeat(540) { pacing.record(9000, 1) }
        assertEquals(17, pacing.interval)
        assertEquals(88, pacing.quality)
    }
}
