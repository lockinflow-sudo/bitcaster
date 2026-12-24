package dev.projectx.arcade

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.FileAlreadyExistsException
import java.util.zip.Deflater
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiscCheckTest {
    @get:Rule val temp = TemporaryFolder()

    private fun check(name: String, data: ByteArray) = DiscCheck.isPs2(name, true) { ByteArrayInputStream(data) }

    private fun iso(system: String) = ByteArray(40 * 2048).also {
        "\u0001CD001\u0001\u0000$system".toByteArray().copyInto(it, 16 * 2048)
    }

    /** A [shift] above zero pads each block, as large files do. */
    private fun cso(iso: ByteArray, block: Int, raw: Boolean, shift: Int = 0): ByteArray {
        val count = iso.size / block
        val align = 1 shl shift
        val body = java.io.ByteArrayOutputStream()
        val head = 24 + 4 * (count + 1)
        val index = ByteBuffer.allocate(head).order(LITTLE_ENDIAN)
            .put("CISO".toByteArray()).putInt(24).putLong(iso.size.toLong()).putInt(block).put(1).put(shift.toByte()).putShort(0)
        fun align() { while ((head + body.size()) % align != 0) body.write(0) }
        for (i in 0 until count) {
            align()
            index.putInt(((head + body.size()) shr shift) or if (raw) Int.MIN_VALUE else 0)
            val data = iso.copyOfRange(i * block, (i + 1) * block)
            if (raw) body.write(data) else {
                val encoder = Deflater(9, true).apply { setInput(data); finish() }
                val out = ByteArray(block * 2)
                body.write(out, 0, encoder.deflate(out))
                encoder.end()
            }
        }
        align()
        index.putInt((head + body.size()) shr shift)
        return index.array() + body.toByteArray()
    }

    private fun chd(size: Long, sector: Int, version: Int = 5) = ByteBuffer.allocate(124)
        .put("MComprHD".toByteArray()).putInt(124).putInt(version)
        .putLong(32, size).putInt(56, sector * 8).putInt(60, sector).array()

    @Test fun discLabelsTellPspFromPs2() {
        for ((system, ps2) in listOf("PLAYSTATION" to true, "PSP GAME" to false)) {
            val iso = iso(system)
            assertEquals(ps2, check("Game.ISO", iso))
            for (block in listOf(2048, 4096, 16384)) for (raw in listOf(true, false)) for (shift in listOf(0, 3)) {
                assertEquals("$system $block $raw $shift", ps2, check("Game.cso", cso(iso, block, raw, shift)))
            }
        }
    }

    @Test fun onlyCdSizedChdsNeedAsking() {
        assertNull(check("Game.chd", chd(700_000_000, 2448)))
        assertNull(check("Old.chd", chd(0, 0, version = 4)))
        assertEquals(true, check("Game.chd", chd(700_000_000, 2048)))
        assertEquals(true, check("Game.chd", chd(4_000_000_000, 2448)))
    }

    @Test fun otherAndDamagedFilesAreLeftToTheImport() {
        for (name in listOf("Game.nes", "Game.cue", "Game.zip", "Game")) assertEquals(false, check(name, ByteArray(0)))
        for (name in listOf("Game.iso", "Game.cso", "Game.chd")) {
            assertEquals(false, check(name, ByteArray(0)))
            assertEquals(false, check(name, ByteArray(100_000)))
        }
        val good = cso(iso("PLAYSTATION"), 2048, false)
        assertEquals(false, check("Game.cso", good.copyOf(300)))
        assertEquals(false, check("Game.cso", good.clone().apply { ByteBuffer.wrap(this).order(LITTLE_ENDIAN).putInt(24 + 17 * 4, 0) }))
        assertEquals(true, check("Demo.elf", ByteArray(0)))
        assertEquals(false, DiscCheck.isPs2("Game.chd", false) { ByteArrayInputStream(chd(1, 2448)) })
    }

    @Test fun movingADiscKeepsEachSystemsSaves() {
        val library = temp.newFolder("roms")
        val saves = temp.newFolder("saves")
        val game = File(library, "Game.chd").apply { writeText("disc") }
        val save = GameFiles(saves, game).auto.apply { parentFile!!.mkdirs(); writeText("state") }
        val moved = moveDisc(library, game)
        assertEquals(Console.PS2, Console.forFile(moved))
        assertFalse(game.exists())
        assertFalse(GameFiles(saves, moved).auto.exists())
        assertTrue(save.isFile)
        File(library, "GAME.CHD").writeText("other")
        assertThrows(FileAlreadyExistsException::class.java) { moveDisc(library, moved) }
        assertEquals("disc", moved.readText())
        File(library, "GAME.CHD").delete()
        assertEquals(game, moveDisc(library, moved))
        assertEquals("state", GameFiles(saves, game).auto.readText())
    }
}
