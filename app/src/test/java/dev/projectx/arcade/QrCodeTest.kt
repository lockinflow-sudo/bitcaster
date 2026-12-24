package dev.projectx.arcade

import org.junit.Assert.*
import org.junit.Test

class QrCodeTest {
    /** A camera finds the code by the three corner squares: a dark ring, a light ring and a dark middle. */
    @Test fun cornersAreWholeAndClearOfTheIcon() {
        val far = QrCode.SIZE - 7
        for ((left, top) in listOf(0 to 0, far to 0, 0 to far)) for (y in 0..6) for (x in 0..6) {
            val ring = maxOf(kotlin.math.abs(x - 3), kotlin.math.abs(y - 3))
            assertEquals("$left,$top $x,$y", ring != 2, QrCode.dark(left + x, top + y))
            assertFalse(QrCode.inGap(left + x, top + y))
        }
    }

    @Test fun iconSpaceIsCentredAndSmallEnoughToRead() {
        val covered = (0 until QrCode.SIZE).flatMap { y -> (0 until QrCode.SIZE).map { it to y } }
            .filter { (x, y) -> QrCode.inGap(x, y) }
        assertEquals(QrCode.GAP * QrCode.GAP, covered.size)
        assertEquals(QrCode.SIZE - 1, covered.minOf { it.first } + covered.maxOf { it.first })
        assertTrue(covered.size < QrCode.SIZE * QrCode.SIZE / 10)
    }
}
