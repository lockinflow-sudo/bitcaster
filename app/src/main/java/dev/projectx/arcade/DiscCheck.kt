package dev.projectx.arcade

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** PSP and PS2 share .iso and .cso, and PlayStation and PS2 share .chd, so the name alone isn't enough. */
internal object DiscCheck {
    private const val VOLUME = 16L * 2048
    /** More than a 100 minute CD holds, in the 2448-byte sectors a CHD uses. */
    private const val CD_LIMIT = 100L * 60 * 75 * 2448

    /**
     * Whether a game is for PS2. Null means it could be a PlayStation or a PS2 game, so ask.
     * Only the start of the file is read, and a file that can't be read is left for the import to report.
     */
    fun isPs2(name: String, ps2: Boolean = BuildConfig.PS2, open: () -> InputStream?): Boolean? {
        val extension = name.substringAfterLast('.').lowercase()
        if (!ps2) return false
        if (extension == "elf") return true
        if (extension !in setOf("iso", "cso", "chd")) return false
        return try {
            val stream = open() ?: return false
            stream.use {
                val input = DataInputStream(it)
                when (extension) {
                    "iso" -> {
                        input.skipFully(VOLUME)
                        ps2Volume(ByteArray(40).also(input::readFully))
                    }
                    "cso" -> ps2Volume(csoVolume(input))
                    else -> chd(input)
                }
            }
        } catch (_: IOException) {
            false
        } catch (_: DataFormatException) {
            false
        }
    }

    private fun ps2Volume(volume: ByteArray): Boolean {
        val text = String(volume, Charsets.US_ASCII)
        return text.startsWith("\u0001CD001\u0001") && "PSP GAME" !in text
    }

    /** Unpacks only the block that holds the volume label. */
    private fun csoVolume(input: DataInputStream): ByteArray {
        val header = ByteBuffer.wrap(ByteArray(24).also(input::readFully)).order(LITTLE_ENDIAN)
        val size = header.getInt(16)
        val shift = header.get(21).toInt()
        if (String(header.array(), 0, 4, Charsets.US_ASCII) != "CISO" || header.get(20) !in 0..1 ||
            size !in 2048..1048576 || size.countOneBits() != 1 || shift !in 0..16) throw IOException("Not a CSO v1 image")
        val block = VOLUME / size
        input.skipFully(block * 4)
        val index = ByteBuffer.wrap(ByteArray(8).also(input::readFully)).order(LITTLE_ENDIAN)
        val start = (index.getInt(0) and Int.MAX_VALUE).toLong() shl shift
        val length = ((index.getInt(4) and Int.MAX_VALUE).toLong() shl shift) - start
        val gap = start - (24 + block * 4 + 8)
        // Alignment padding can follow the packed data.
        if (gap < 0 || length !in 1..2L * size + (1L shl shift)) throw IOException("Damaged CSO index")
        input.skipFully(gap)
        val packed = ByteArray(length.toInt()).also(input::readFully)
        val offset = (VOLUME % size).toInt()
        val data = if (index.getInt(0) < 0) packed else ByteArray(offset + 40).also { out ->
            val decoder = Inflater(true)
            try {
                decoder.setInput(packed)
                var done = 0
                while (done < out.size) {
                    val n = decoder.inflate(out, done, out.size - done)
                    if (n == 0) throw EOFException()
                    done += n
                }
            } finally {
                decoder.end()
            }
        }
        if (data.size < offset + 40) throw EOFException()
        return data.copyOfRange(offset, offset + 40)
    }

    /** A DVD image is PS2. A CD can be either, and its label is packed in one of several formats. */
    private fun chd(input: DataInputStream): Boolean? {
        val header = ByteBuffer.wrap(ByteArray(16).also(input::readFully))
        if (String(header.array(), 0, 8, Charsets.US_ASCII) != "MComprHD") return false
        if (header.getInt(12) != 5) return null
        val rest = ByteBuffer.wrap(ByteArray(48).also(input::readFully))
        val size = rest.getLong(16)
        val sector = rest.getInt(44)
        return if (sector == 2048 || size > CD_LIMIT) true else null
    }

    private fun DataInputStream.skipFully(count: Long) {
        var left = count
        while (left > 0) {
            val n = skip(left)
            if (n > 0) left -= n
            else {
                readByte()
                left--
            }
        }
    }
}

/**
 * Moves a .chd between PlayStation and PS2 and returns its new place. Saves belong to one system,
 * so they stay where they are and return if the game is moved back.
 */
internal fun moveDisc(library: File, game: File): File {
    val folder = if (Console.forFile(game) == Console.PS2) library
        else File(library, Console.PS2_FOLDER).apply { check(isDirectory || mkdir()) }
    if (folder.listFiles().orEmpty().any { it.name.equals(game.name, true) })
        throw java.nio.file.FileAlreadyExistsException(game.name)
    return File(folder, game.name).also { check(game.renameTo(it)) }
}
