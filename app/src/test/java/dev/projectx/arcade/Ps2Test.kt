package dev.projectx.arcade

import java.io.IOException
import java.io.InterruptedIOException
import java.nio.file.FileAlreadyExistsException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Ps2Test {
    @get:Rule val temp = TemporaryFolder()
    private val importer get() = GameImport(temp.root, ps2 = true)
    private val elf = ByteArray(64).apply {
        byteArrayOf(127, 69, 76, 70, 1, 1).copyInto(this)
        this[16] = 2
        this[18] = 8
    }

    @Test fun discsKeepTheirExtensionsAndDoNotReplaceOtherSystems() {
        val iso = ByteArray(2048 * 17)
        "\u0001CD001\u0001".toByteArray().copyInto(iso, 16 * 2048)
        val cso = java.nio.ByteBuffer.allocate(32).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("CISO".toByteArray()).putInt(24).putLong(2048).putInt(2048).put(1).array()
        for ((name, data) in listOf("Game.iso" to iso, "Game.CSO" to cso,
                "Game.chd" to "MComprHD".toByteArray().copyOf(16))) {
            val original = temp.newFile(name).apply { writeText("original") }
            val game = importer.add("../$name", data.inputStream(), asPs2 = true).single()
            assertEquals("PS2-$name", saveKey(game))
            assertEquals(if (name.endsWith("chd")) "PLAYSTATION-$name" else "PSP-$name", saveKey(original))
            assertEquals("original", original.readText())
            assertArrayEquals(data, game.readBytes())
            assertThrows(FileAlreadyExistsException::class.java) {
                importer.add(name.uppercase(), data.inputStream(), asPs2 = true)
            }
            GameFiles(temp.root, game).delete()
            assertTrue(original.isFile)
        }
    }

    @Test fun homebrewHasItsOwnSavesAndSkipsLegacyMigration() {
        val legacy = temp.newFile("Demo.state")
        val game = importer.add("Demo.ELF", elf.inputStream()).single()
        val files = GameFiles(temp.root, game)
        files.migrate(listOf(game))
        assertTrue(legacy.exists())
        assertFalse(files.quick.exists())
        assertEquals("PS2-Demo.ELF.auto", files.auto.name)
        assertEquals("PS2", LibraryGame(files).badge)
        assertEquals(0L, Console.PS2.recoveryIntervalMs)
        assertTrue(Console.PS2.landscape)
    }

    @Test fun failedImportsLeaveNoGame() {
        val off = GameImport(temp.root, ps2 = false)
        assertTrue(off.add("Demo.elf", elf.inputStream()).isEmpty())
        assertTrue(off.add("Demo.iso", elf.inputStream(), asPs2 = true).isEmpty())
        assertTrue(importer.add("Other.nes", elf.inputStream(), asPs2 = true).isEmpty())
        assertThrows(InvalidPs2Image::class.java) { importer.add("Demo.elf", ByteArray(64).inputStream()) }
        assertThrows(IOException::class.java) { importer.add("Demo.elf", elf.inputStream(), 65) }
        assertThrows(InvalidPs2Image::class.java) {
            importer.add("Bad.cso", "CISO".toByteArray().copyOf(24).inputStream(), asPs2 = true)
        }
        val small = GameImport(temp.root, ImportLimits(ps2Disc = 8), ps2 = true)
        assertThrows(ImportTooLarge::class.java) { small.add("Test.iso", elf.inputStream(), asPs2 = true) }
        val stop = GameImport(temp.root, ps2 = true) { _, _ -> throw InterruptedIOException() }
        assertThrows(InterruptedIOException::class.java) { stop.add("Demo.elf", elf.inputStream()) }
        assertFalse(temp.root.walkTopDown().any { it.isFile })
    }

    @Test fun sticksArbitrateIndependentlyAndClearOnPause() {
        val events = mutableListOf<Pair<Boolean, Float>>()
        val players = PlayerInputs(1, { _, _, _ -> }, { _, _, _ -> }) { _, x, _, right -> events += right to x }
        players.stick(0, .3f, 0f)
        players.stick(0, .7f, 0f, right = true)
        players.stick(0, -1f, 0f, touch = true, right = true)
        players.stick(0, 0f, 0f, touch = true, right = true)
        players.clear()
        assertEquals(listOf(false to .3f, true to .7f, true to -1f, true to .7f, false to 0f, true to 0f), events)
    }
}
