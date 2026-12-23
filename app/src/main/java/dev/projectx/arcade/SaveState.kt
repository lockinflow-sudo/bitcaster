package dev.projectx.arcade

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

// BCSTATE, one version byte, original size (big endian), then one checksummed zlib stream.
private const val MAGIC = 0x4243535441544500L
private const val VERSION = 1L
private const val BUFFER = 64 * 1024
private const val MAX_STATE = 128 * 1024 * 1024 // Includes PPSSPP's largest startup buffer.

/** Games.io only. Stream to the staging file so a PSP save needs no second state-sized buffer. */
internal fun File.replaceState(state: ByteArray) {
    require(state.size in 1..MAX_STATE)
    replaceFile { temp ->
        val encoder = Deflater(Deflater.BEST_SPEED)
        try {
            DataOutputStream(temp.outputStream()).use { output ->
                output.writeLong(MAGIC or VERSION)
                output.writeInt(state.size)
                val compressed = DeflaterOutputStream(output, encoder, BUFFER)
                compressed.write(state)
                compressed.finish()
            }
        } finally {
            encoder.end()
        }
    }
}

/** Load old raw slots in place. Only a subsequent save upgrades the file. */
internal fun File.readState(): ByteArray = DataInputStream(inputStream().buffered()).use { input ->
    val bytes = length()
    if (bytes == 0L) throw IOException("Empty save state")
    input.mark(8)
    val header = if (bytes >= 8) input.readLong() else 0L
    if (header and -256L != MAGIC) {
        if (bytes > MAX_STATE) throw IOException("Oversized save state")
        input.reset()
        return@use ByteArray(bytes.toInt()).also(input::readFully)
    }
    if (header != (MAGIC or VERSION)) throw IOException("Unsupported save state version")
    val size = input.readInt()
    if (size !in 1..MAX_STATE) throw IOException("Invalid save state size")
    val decoder = Inflater()
    try {
        val stream = DataInputStream(InflaterInputStream(input, decoder, BUFFER))
        val state = ByteArray(size)
        stream.readFully(state)
        // Read through the checksum, even if the last output byte filled the buffer exactly.
        if (stream.read() != -1 || !decoder.finished() || decoder.remaining != 0 || input.read() != -1)
            throw IOException("Invalid save state stream")
        state
    } finally {
        decoder.end()
    }
}
