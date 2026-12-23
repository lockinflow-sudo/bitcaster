package dev.projectx.arcade

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.Inflater

internal class InvalidPspImage : IOException("Expected a PSP game ISO or CSO v1 image")

/** CSO v1 has a little-endian index and independent raw DEFLATE streams. No temporary ISO. */
internal object Cso {
    const val MAX_IMAGE = 2L * 1024 * 1024 * 1024
    private const val SECTOR = 2048
    private const val PVD = 16 * SECTOR
    private const val HEADER = 24
    private const val MAGIC = 0x4f534943 // CISO

    private fun valid(condition: Boolean) {
        if (!condition) throw InvalidPspImage()
    }

    private fun volumeSize(data: ByteArray, offset: Int): Long {
        valid(data[offset] == 1.toByte() && String(data, offset + 1, 5, Charsets.US_ASCII) == "CD001")
        val system = String(data, offset + 8, 10, Charsets.US_ASCII)
        valid(system.startsWith("PSP GAME") || system == "\"PSP GAME\"")
        val sectors = ByteBuffer.wrap(data).order(LITTLE_ENDIAN).getInt(offset + 80)
        valid(sectors > 16)
        return sectors.toLong() * SECTOR
    }

    fun compress(source: InputStream, target: File, length: Long?, progress: (String, Int) -> Unit) {
        val input = DataInputStream(source.buffered(65536))
        val prefix = ByteArray(PVD + SECTOR)
        input.readFully(prefix)
        val volume = volumeSize(prefix, PVD)
        val size = length ?: volume
        if (size > MAX_IMAGE) throw ImportTooLarge()
        valid(size >= volume && size % SECTOR == 0L)
        val blocks = (size / SECTOR).toInt()
        val index = ByteBuffer.allocate(HEADER + (blocks + 1) * 4).order(LITTLE_ENDIAN)
        // Bit 31 marks uncompressed data. Use two-byte offsets if even raw sectors could overflow.
        val shift = if (size + index.capacity() > Int.MAX_VALUE) 1 else 0
        index.putInt(MAGIC).putInt(HEADER).putLong(size).putInt(SECTOR).put(1).put(shift.toByte()).putShort(0)
        val digest = MessageDigest.getInstance("SHA-256")
        val sector = ByteArray(SECTOR)
        val packed = ByteArray(SECTOR)
        val encoder = Deflater(Deflater.BEST_SPEED, true)
        try {
            target.outputStream().use { file ->
                var position = index.capacity().toLong()
                file.channel.position(position)
                val out = file.buffered(65536)
                repeat(blocks) { i ->
                    if (i % 512 == 0) progress("Compressing", i * 100 / blocks)
                    if (i < 17) prefix.copyInto(sector, 0, i * SECTOR, (i + 1) * SECTOR)
                    else input.readFully(sector)
                    digest.update(sector)
                    encoder.reset()
                    encoder.setInput(sector)
                    encoder.finish()
                    val bytes = encoder.deflate(packed)
                    val raw = !encoder.finished() || bytes >= SECTOR
                    index.putInt((position shr shift).toInt() or if (raw) Int.MIN_VALUE else 0)
                    val count = if (raw) SECTOR else bytes
                    out.write(if (raw) sector else packed, 0, count)
                    position += count
                    if (shift == 1 && count % 2 != 0) {
                        out.write(0)
                        position++
                    }
                }
                valid(input.read() == -1)
                out.flush()
                index.putInt((position shr shift).toInt())
                file.channel.position(0)
                file.write(index.array())
            }
        } finally {
            encoder.end()
        }
        valid(digest.digest().contentEquals(verify(target, progress)))
    }

    /** Check the persisted index and every block before the staged file becomes a library entry. */
    fun verify(file: File, progress: (String, Int) -> Unit): ByteArray =
        DataInputStream(file.inputStream().buffered(65536)).use { input ->
            val header = ByteBuffer.allocate(HEADER).order(LITTLE_ENDIAN)
            input.readFully(header.array())
            valid(header.int == MAGIC && header.int in listOf(0, HEADER))
            val size = header.long
            val block = header.int
            val version = header.get().toInt()
            val shift = header.get().toInt()
            valid(size in (PVD + SECTOR).toLong()..MAX_IMAGE && size % SECTOR == 0L)
            valid(version in 0..1 && shift in 0..12 && block in SECTOR..65536 && block.countOneBits() == 1)
            val blocks = ((size + block - 1) / block).toInt()
            val index = ByteBuffer.allocate((blocks + 1) * 4).order(LITTLE_ENDIAN)
            input.readFully(index.array())
            fun offset(entry: Int) = (entry.toLong() and 0x7fffffff) shl shift
            var entry = index.int
            val gap = offset(entry) - HEADER - index.capacity()
            valid(gap in 0 until (1L shl shift))
            input.readFully(ByteArray(gap.toInt()))
            val packed = ByteArray(block + (1 shl shift))
            val plain = ByteArray(block + 1)
            val digest = MessageDigest.getInstance("SHA-256")
            val decoder = Inflater(true)
            try {
                repeat(blocks) { i ->
                    if (i % 512 == 0) progress("Verifying", i * 100 / blocks)
                    val next = index.int
                    val bytes = offset(next) - offset(entry)
                    valid(bytes in 1..packed.size.toLong())
                    input.readFully(packed, 0, bytes.toInt())
                    val start = i.toLong() * block
                    val count = minOf(block.toLong(), size - start).toInt()
                    if (entry < 0) {
                        valid(bytes >= count)
                        packed.copyInto(plain, 0, 0, count)
                    } else {
                        decoder.reset()
                        decoder.setInput(packed, 0, bytes.toInt())
                        val produced = decoder.inflate(plain)
                        valid(decoder.finished() && produced in count..block)
                    }
                    if (PVD.toLong() in start until start + count) valid(volumeSize(plain, PVD - start.toInt()) <= size)
                    digest.update(plain, 0, count)
                    entry = next
                }
                valid(input.read() == -1)
                digest.digest()
            } finally {
                decoder.end()
            }
        }
}
