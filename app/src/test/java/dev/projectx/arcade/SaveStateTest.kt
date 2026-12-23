package dev.projectx.arcade

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveStateTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun everyConsoleAndSlotRoundTripsWithoutChangingBatterySaves() {
        val saves = temp.newFolder()
        val state = ByteArray(128 * 1024) { (it % 37).toByte() }
        for (console in Console.entries) {
            val game = temp.newFile("Sample.${console.extensions.first()}")
            val files = GameFiles(saves, game)
            files.migrate(listOf(game))
            files.sram.replaceBytes(state)
            for (slot in listOf(files.quick, files.auto, files.handoff)) {
                slot.replaceState(state)
                assertTrue(slot.length() < state.size / 2)
                assertArrayEquals(state, slot.readState())
            }
            assertArrayEquals(state, files.sram.readBytes())
        }
    }

    @Test fun rawFilesRemainUntouchedUntilResaved() {
        val slot = temp.newFile()
        for (size in listOf(1, 7, 8, 65536, 180000)) {
            val state = Random(size).nextBytes(size)
            slot.writeBytes(state)
            assertArrayEquals(state, slot.readState())
            assertArrayEquals(state, slot.readBytes())
            slot.replaceState(state)
            assertArrayEquals(state, slot.readState())
        }
    }

    @Test fun rejectsTruncationDamageTrailingBytesAndInvalidSizes() {
        val slot = temp.newFile()
        val size = 65536
        slot.replaceState(ByteArray(size))
        val encoded = slot.readBytes()
        val invalid = listOf(ByteArray(0), encoded.copyOf(8), encoded.copyOf(encoded.size - 1),
            encoded + 0.toByte(), encoded.clone().apply { this[7] = 2 },
            encoded.clone().apply { this[lastIndex] = (last() + 1).toByte() }) +
            listOf(-1, 0, size - 1, size + 1, Int.MAX_VALUE).map {
                ByteBuffer.wrap(encoded.clone()).putInt(8, it).array()
            }
        for (bad in invalid) {
            slot.writeBytes(bad)
            assertThrows(IOException::class.java) { slot.readState() }
        }
    }

    @Test fun failedReplacementPreservesPreviousStateAndRemovesTemporaryFile() {
        val slot = temp.newFile("game.auto")
        val previous = ByteArray(4096) { 42 }
        slot.replaceState(previous)
        assertThrows(IOException::class.java) {
            slot.replaceFile {
                it.writeBytes(byteArrayOf(1))
                throw IOException("Interrupted write")
            }
        }
        assertArrayEquals(previous, slot.readState())
        assertFalse(File(slot.parentFile, "game.auto.tmp").exists())
    }

    @Test fun pspSizedStateRoundTrips() {
        val slot = temp.newFile()
        val state = ByteArray(40 * 1024 * 1024) { (it ushr 12).toByte() }
        slot.replaceState(state)
        assertArrayEquals(state, slot.readState())
    }
}
