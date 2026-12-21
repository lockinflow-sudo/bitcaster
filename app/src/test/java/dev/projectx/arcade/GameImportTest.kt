package dev.projectx.arcade

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameImportTest {
    @get:Rule val temp = TemporaryFolder()
    private val limits = ImportLimits(game = 1000, disc = 5000, archive = 100_000, unpacked = 200_000, games = 5)

    private fun zip(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { out ->
            for ((name, data) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(data)
                out.closeEntry()
            }
        }
    }.toByteArray()

    private fun add(name: String, data: ByteArray, limits: ImportLimits = this.limits) =
        GameImport(temp.root, limits).add(name, data.inputStream()).map(File::getName)

    private fun library() = temp.root.list()!!.sorted()

    @Test fun addsOneGameOrEveryGameInAZip() {
        assertEquals(listOf("One.nes"), add("One.nes", byteArrayOf(1)))
        assertEquals(listOf("Three.gbc", "Two.gb"),
            add("pack.ZIP", zip("a/Two.gb" to byteArrayOf(2), "readme.txt" to byteArrayOf(9), "Three.gbc" to byteArrayOf(3))))
        assertEquals(listOf("One.nes", "Three.gbc", "Two.gb"), library())
        assertArrayEquals(byteArrayOf(2), File(temp.root, "Two.gb").readBytes())
    }

    @Test fun ignoresFilesThatAreNotGames() {
        assertTrue(add("notes.txt", byteArrayOf(1)).isEmpty())
        assertTrue(add("Empty.nes", ByteArray(0)).isEmpty())
        assertTrue(add("pack.zip", zip("readme.txt" to byteArrayOf(1))).isEmpty())
        assertTrue(library().isEmpty())
    }

    @Test fun sameNameInTwoFoldersCountsOnce() {
        assertEquals(listOf("Game.nes"), add("pack.zip", zip("US/Game.nes" to byteArrayOf(1), "EU/Game.nes" to byteArrayOf(2))))
    }

    @Test fun discImagesMayBeLargerThanCartridges() {
        assertEquals(listOf("Disc.chd"), add("Disc.chd", ByteArray(4000)))
        assertEquals(emptyList<String>(), add("Big.sfc", ByteArray(4000)))
        assertEquals(emptyList<String>(), add("Huge.pbp", ByteArray(6000)))
        assertEquals(listOf("Disc.chd"), library())
    }

    @Test fun skipsAnOversizedGameAndKeepsTheRest() {
        assertEquals(listOf("Exact.gb"), add("pack.zip", zip("Huge.nes" to ByteArray(1001), "Exact.gb" to ByteArray(1000))))
        assertTrue(add("Huge.nes", ByteArray(1001)).isEmpty())
        assertEquals(listOf("Exact.gb"), library())
    }

    @Test fun goingOverALimitAddsNothingAndCleansUp() {
        add("Mine.nes", byteArrayOf(7))
        val many = Array(6) { "Game$it.nes" to byteArrayOf(1) }
        assertThrows(ImportTooLarge::class.java) { add("many.zip", zip(*many)) }
        val total = limits.copy(unpacked = 1500)
        assertThrows(ImportTooLarge::class.java) {
            add("total.zip", zip("A.nes" to ByteArray(800), "B.nes" to ByteArray(800)), total)
        }
        assertThrows(ImportTooLarge::class.java) { add("archive.zip", ByteArray(100_001)) }
        assertEquals(listOf("Mine.nes"), library())
    }

    @Test fun oversizedGamesCountTowardsTheTotal() {
        val bombs = Array(4) { "Bomb$it.nes" to ByteArray(500_000) }
        assertThrows(ImportTooLarge::class.java) { add("bombs.zip", zip(*bombs)) }
        assertTrue(library().isEmpty())
    }

    @Test fun damagedZipAddsNothing() {
        assertThrows(ZipException::class.java) { add("bad.zip", byteArrayOf(1, 2, 3)) }
        assertTrue(library().isEmpty())
    }

    @Test fun clearsAnInterruptedImport() {
        File(temp.root, ".import-123/games").mkdirs()
        File(temp.root, ".import-456.part").writeText("old")
        add("One.nes", byteArrayOf(1))
        assertEquals(listOf("One.nes"), library())
    }
}
