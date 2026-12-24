package dev.projectx.arcade

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun sizesCoverTracksAndSavesOnce() {
        val roms = temp.newFolder("roms")
        val saves = temp.newFolder("saves")
        fun rom(name: String, size: Int) = File(roms, name).apply { writeBytes(ByteArray(size)) }
        rom("Track 1.bin", 100)
        rom("Track 2.bin", 50)
        val one = File(roms, "One.cue").apply { writeText("FILE \"Track 1.bin\" BINARY\nFILE \"Track 2.bin\" BINARY\nFILE \"Gone.bin\" BINARY\n") }
        val two = File(roms, "Two.cue").apply { writeText("FILE \"Track 1.bin\" BINARY\n") }
        val nes = rom("Three.nes", 7)
        val files = GameFiles(saves, nes)
        files.auto.apply { parentFile!!.mkdirs(); writeBytes(ByteArray(3)) }
        files.sram.writeBytes(ByteArray(2))
        assertEquals(listOf("One.cue", "Track 1.bin", "Track 2.bin"), GameFiles(saves, one).parts().map { it.name })
        val sizes = measure(listOf(one, two, nes).map { LibraryGame(GameFiles(saves, it)) })
        assertEquals(listOf(one.length() + 150, two.length(), 7L), sizes.map { it.gameBytes })
        assertEquals(listOf(0L, 0L, 5L), sizes.map { it.saveBytes })
        assertEquals(12L, sizes.last().total)
    }

    @Test fun aSheetAndItsTracksAreOneDisc() {
        val set = discSet("Game (USA).cue")
        assertEquals(set, discSet("Game (USA) (Track 01).bin"))
        assertEquals(set, discSet("Game (USA) (Track 2).BIN"))
        assertEquals(set, discSet("Game (USA).bin"))
        assertNotEquals(discSet("Game (Disc 1).cue"), discSet("Game (Disc 2).cue"))
        assertNotEquals(discSet("Game.gb"), discSet("Game.gba"))
    }
}
