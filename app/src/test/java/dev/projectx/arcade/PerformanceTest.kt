package dev.projectx.arcade

import android.view.KeyEvent.KEYCODE_BUTTON_A
import org.junit.Assert.*
import org.junit.Test

class PerformanceTest {
    @Test fun tvLimitsPreserveAspectAndNeverUpscale() {
        assertEquals(1920 to 1080, tvBuffer(3840, 2160, 1080))
        assertEquals(1280 to 720, tvBuffer(1920, 1080, 720))
        assertEquals(640 to 480, tvBuffer(640, 480, 720))
        assertEquals(960 to 720, tvBuffer(1600, 1200, 720))
        assertEquals(1920 to 810, tvBuffer(2560, 1080, 1080))
    }

    @Test fun tvPictureRemovesOnlyTheFittedBars() {
        for (screen in listOf(16f / 9, 4f / 3, 9f / 16, 21f / 9)) {
            for (console in Console.entries) {
                val game = console.aspect
                assertEquals(1f to 1f, TvPicture.ORIGINAL.scale(screen, game))
                val (x, y) = TvPicture.FULL.scale(screen, game)
                assertEquals(1f, minOf(1f, game / screen) * x, .0001f)
                assertEquals(1f, minOf(1f, screen / game) * y, .0001f)
                val zoom = maxOf(x, y)
                assertEquals(zoom to zoom, TvPicture.ZOOM.scale(screen, game))
            }
        }
    }

    @Test fun pspScalesMatchCoreOptions() {
        assertEquals(listOf("480x272", "960x544", "1440x816", "1920x1088"), (1..4).map(::pspResolution))
    }

    @Test fun largeStatesUseLongerRecoveryInterval() {
        assertEquals(15000L, Console.PLAYSTATION.recoveryIntervalMs)
        assertEquals(15000L, Console.SNES.recoveryIntervalMs)
        assertEquals(3000L, Console.NES.recoveryIntervalMs)
        assertEquals(3000L, Console.GAME_BOY.recoveryIntervalMs)
    }

    @Test fun combinedInputIsImmediateAndShortTapsSurviveRetry() {
        val sent = mutableListOf<ByteArray>()
        var busy = false
        var scheduled = 0
        val queue = HidReports({ !busy && sent.add(it) }, { scheduled++ }, { fail() })
        val pad = GamepadReport()
        pad.move(1, 0)
        pad.button(KEYCODE_BUTTON_A, true)
        queue.submit(pad.bytes())
        assertArrayEquals(byteArrayOf(2, 0, 127, 0), sent.single())
        busy = true
        pad.button(KEYCODE_BUTTON_A, false)
        queue.submit(pad.bytes())
        pad.button(KEYCODE_BUTTON_A, true)
        queue.submit(pad.bytes())
        assertEquals(1, scheduled)
        busy = false
        queue.retry()
        assertEquals(listOf(2, 0, 2), sent.map { it[0].toInt() })
    }

    @Test fun retryIsBoundedAndNeutralCancelsPendingInput() {
        var failures = 0
        var schedules = 0
        val queue = HidReports({ false }, { schedules++ }, { failures++ })
        queue.submit(byteArrayOf(1))
        repeat(4) { queue.retry() }
        assertEquals(2, schedules)
        assertEquals(1, failures)
        val sent = mutableListOf<ByteArray>()
        val reports = HidReports({ it[0].toInt() == 0 && sent.add(it) }, {}, { fail() })
        reports.submit(byteArrayOf(1))
        reports.clear()
        reports.submit(byteArrayOf(0))
        reports.retry()
        assertArrayEquals(byteArrayOf(0), sent.single())
    }
}
