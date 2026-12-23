package dev.projectx.arcade

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.nio.file.FileAlreadyExistsException
import java.security.MessageDigest
import java.util.zip.Inflater
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CsoTest {
    @get:Rule val temp = TemporaryFolder()
    private val library get() = temp.root
    private val importer get() = GameImport(library, psp = true)

    // Synthetic disc, with both incompressible and compressible sectors. No game data.
    private fun image(blocks: Int = 64): ByteArray {
        val data = ByteArray(blocks * 2048)
        Random(42).nextBytes(data, 0, 2048)
        val pvd = 16 * 2048
        "\u0001CD001\u0001 PSP GAME".toByteArray().copyInto(data, pvd)
        ByteBuffer.wrap(data).order(LITTLE_ENDIAN).putInt(pvd + 80, blocks)
        return data
    }

    @Test fun importsAndReadsRandomSectorsByAbsoluteOffset() {
        val iso = image()
        val file = importer.add("folder/Test.ISO", iso.inputStream()).single()
        assertEquals("Test.cso", file.name)
        assertEquals("PSP-Test.cso", saveKey(file))
        assertTrue(file.length() < iso.size)
        val bytes = file.readBytes()
        val header = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN)
        assertEquals("CISO", String(bytes, 0, 4))
        assertEquals(24, header.getInt(4))
        assertEquals(iso.size.toLong(), header.getLong(8))
        assertEquals(2048, header.getInt(16))
        assertEquals(1, bytes[20].toInt())
        assertEquals(0, bytes[21].toInt())
        assertTrue(header.getInt(24) < 0)
        assertTrue(header.getInt(28) > 0)
        for (i in (0 until 64).shuffled()) {
            val entry = header.getInt(24 + i * 4)
            val start = entry and Int.MAX_VALUE
            val end = header.getInt(28 + i * 4) and Int.MAX_VALUE
            val sector = ByteArray(2048)
            if (entry < 0) bytes.copyInto(sector, 0, start, end)
            else {
                val decoder = Inflater(true)
                try {
                    decoder.setInput(bytes, start, end - start)
                    assertEquals(2048, decoder.inflate(sector))
                } finally { decoder.end() }
            }
            assertArrayEquals(iso.copyOfRange(i * 2048, (i + 1) * 2048), sector)
        }
        assertEquals(bytes.size, header.getInt(24 + 64 * 4))
        assertArrayEquals(bytes, importer.add("Copy.CSO", bytes.inputStream()).single().readBytes())
        assertThrows(FileAlreadyExistsException::class.java) { importer.add("test.iso", image(65).inputStream()) }
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun rejectsDamagedImagesAndCleansStaging() {
        val iso = image()
        val file = importer.add("Test.iso", iso.inputStream()).single()
        val data = file.readBytes()
        file.delete()
        for (bad in listOf(data.copyOf(9), data.copyOf(data.size - 1),
            data.clone().apply { this[20] = 2 },
            data.clone().apply { ByteBuffer.wrap(this).order(LITTLE_ENDIAN).putInt(28, 0) })) {
            assertThrows(IOException::class.java) { importer.add("Bad.cso", bad.inputStream()) }
        }
        assertThrows(InvalidPspImage::class.java) { importer.add("Other.iso", ByteArray(65536).inputStream()) }
        assertThrows(IOException::class.java) { importer.add("Short.iso", iso.copyOf(60000).inputStream()) }
        assertThrows(ImportTooLarge::class.java) { importer.add("Big.iso", iso.inputStream(), Cso.MAX_IMAGE + 1) }
        assertTrue(library.list()!!.isEmpty())
    }

    @Test fun progressCanCancelBeforeCommitAndStandardBuildSkipsPsp() {
        val data = image(1025)
        val phases = mutableSetOf<String>()
        val stop = GameImport(library, psp = true) { phase, _ ->
            phases += phase
            if (phase == "Verifying") throw IOException("Cancelled")
        }
        assertThrows(IOException::class.java) { stop.add("Cancel.iso", data.inputStream()) }
        assertEquals(setOf("Compressing", "Verifying"), phases)
        assertTrue(GameImport(library, psp = false).add("Hidden.iso", data.inputStream()).isEmpty())
        assertTrue(library.list()!!.isEmpty())
    }

    @Test fun acceptsProviderLengthWithPaddingAndShortReads() {
        val iso = image() + ByteArray(2048)
        val stream = object : java.io.ByteArrayInputStream(iso) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(73, len))
        }
        val game = importer.add("Padded.iso", stream, iso.size.toLong()).single()
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(iso), Cso.verify(game) { _, _ -> })
    }
}
