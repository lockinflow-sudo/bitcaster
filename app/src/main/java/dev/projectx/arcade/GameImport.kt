package dev.projectx.arcade

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/** Caps on what one import may write. A small ZIP can otherwise expand to fill the phone. */
internal data class ImportLimits(
    /** Cartridge games are a few MB at most; anything far bigger isn't one. */
    val game: Long = 32L * 1024 * 1024,
    /** A PlayStation disc is up to about 800 MB, a little less as a compressed image. */
    val disc: Long = 1024L * 1024 * 1024,
    val ps2Disc: Long = 9L * 1024 * 1024 * 1024,
    val archive: Long = 128L * 1024 * 1024,
    val unpacked: Long = 256L * 1024 * 1024,
    val games: Int = 1000,
)

internal class InvalidPs2Image : IOException("Invalid PS2 file header")
internal class ImportTooLarge : IOException("The import is over the size limit")

/**
 * Copies games into [library]. Everything is written to a staging folder first, so an import that fails
 * or goes over a limit adds nothing. Call from one thread at a time.
 */
internal class GameImport(private val library: File, private val limits: ImportLimits = ImportLimits(),
    private val psp: Boolean = BuildConfig.PSP,
    private val ps2: Boolean = BuildConfig.PS2,
    private val progress: (String, Int) -> Unit = { _, _ -> },
) {
    /** Returns the games added, empty when [input] holds nothing playable. */
    fun add(name: String, input: InputStream, length: Long? = null, asPs2: Boolean = false): List<File> {
        // A previous import may have been killed part way through.
        library.listFiles { file -> file.name.startsWith(STAGING) }?.forEach(File::deleteRecursively)
        val staging = File(library, STAGING + System.nanoTime())
        check(staging.mkdir())
        try {
            val games = File(staging, "games").apply { check(mkdir()) }
            if (asPs2 || name.endsWith(".elf", true)) {
                if (!ps2) return emptyList()
                return savePs2(staging, name, input, length)
            }
            if (name.endsWith(".zip", ignoreCase = true)) {
                val archive = File(staging, "archive")
                if (copy(input, archive, limits.archive) > limits.archive) throw ImportTooLarge()
                unpack(archive, games)
            } else importName(name)?.let {
                val target = File(games, it)
                if (Console.forFile(target) != Console.PSP) save(input, target)
                else if (psp) savePsp(input, target, length)
            }
            return games.listFiles().orEmpty().sortedBy { it.name }.mapNotNull { game ->
                File(library, game.name).takeIf(game::renameTo)
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun savePs2(staging: File, name: String, input: InputStream, length: Long?): List<File> {
        val folder = File(library, Console.PS2_FOLDER).apply { check(isDirectory || mkdir()) }
        val target = File(folder, importName(name) ?: return emptyList())
        if (Console.forFile(target) != Console.PS2) return emptyList()
        if (folder.listFiles().orEmpty().any { it.name.equals(target.name, true) })
            throw java.nio.file.FileAlreadyExistsException(target.name)
        val limit = if (target.extension.equals("elf", true)) limits.game else limits.ps2Disc
        if (length != null && length > limit) throw ImportTooLarge()
        val part = File(staging, "part")
        val size = copy(input, part, limit) { bytes ->
            progress("Copying", if (length != null && length > 0) minOf(100L, bytes * 100 / length).toInt() else -1)
        }
        if (size > limit) throw ImportTooLarge()
        if (size == 0L || (length != null && length != size)) throw IOException("Incomplete PS2 image")
        // Reject mislabeled files before passing them to the native disc and executable loaders.
        if (!validPs2Header(part, target.extension.lowercase())) throw InvalidPs2Image()
        check(part.renameTo(target))
        return listOf(target)
    }

    private fun validPs2Header(part: File, extension: String) = RandomAccessFile(part, "r").use { file ->
        fun text(count: Int) = String(ByteArray(count).also(file::readFully), Charsets.US_ASCII)
        val size = file.length()
        when (extension) {
            "elf" -> {
                if (size < 52 || text(6) != "\u007fELF\u0001\u0001") return@use false
                file.seek(16)
                file.readInt() == 0x02000800 // Little-endian executable, MIPS
            }
            "chd" -> size >= 16 && text(8) == "MComprHD"
            "cso" -> {
                if (size < 24 || text(4) != "CISO") return@use false
                file.seek(8)
                val bytes = java.lang.Long.reverseBytes(file.readLong())
                val block = Integer.reverseBytes(file.readInt())
                val version = file.readUnsignedByte()
                val shift = file.readUnsignedByte()
                bytes in 2048..limits.ps2Disc && block in 2048..1048576 && block.countOneBits() == 1 &&
                    version <= 1 && shift <= 16 && 24 + 4 * (1 + (bytes + block - 1) / block) <= size
            }
            "iso" -> {
                file.seek(16L * 2048)
                size >= file.filePointer + 40 && text(7) == "\u0001CD001\u0001" && "PSP GAME" !in text(32)
            }
            else -> false
        }
    }

    private fun savePsp(input: InputStream, target: File, length: Long?) {
        val name = target.nameWithoutExtension + ".cso"
        if (library.listFiles().orEmpty().any { it.name.equals(name, ignoreCase = true) })
            throw java.nio.file.FileAlreadyExistsException(name)
        val output = File(target.parentFile, name)
        if (target.extension.equals("iso", true)) {
            Cso.compress(input, output, length, progress)
        } else {
            val limit = Cso.MAX_IMAGE + 8 * 1024 * 1024
            if (copy(input, output, limit) > limit) throw ImportTooLarge()
            Cso.verify(output, progress)
        }
    }

    /** ZipFile reads only the entries asked for. ZipInputStream would inflate the skipped ones too. */
    private fun unpack(archive: File, games: File) = ZipFile(archive).use { zip ->
        var total = 0L
        var count = 0
        for (entry in zip.entries()) {
            // Keep only the file name: folders inside the zip are ignored.
            val name = importName(entry.name)
            if (entry.isDirectory || name == null) continue
            // Disc conversion takes a direct picker stream. Keep ZIP expansion limits unchanged.
            if (Console.forFile(File(name))?.hardware == true) continue
            if (++count > limits.games) throw ImportTooLarge()
            total += zip.getInputStream(entry).use { save(it, File(games, name)) }
            if (total > limits.unpacked) throw ImportTooLarge()
        }
    }

    /** Keeps one game unless it is empty or implausibly large. Returns the bytes written while finding out. */
    private fun save(input: InputStream, target: File): Long {
        val part = File(target.parentFile!!.parentFile, "part")
        val limit = if (Console.forFile(target)?.disc == true) limits.disc else limits.game
        val size = copy(input, part, limit)
        if (size in 1..limit) check(part.renameTo(target)) else part.delete()
        return size
    }

    /** Stops as soon as [limit] is passed, so the result is over the limit by at most one buffer. */
    private fun copy(input: InputStream, target: File, limit: Long, report: ((Long) -> Unit)? = null): Long = target.outputStream().use { out ->
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (total <= limit) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            total += n
            report?.invoke(total)
        }
        total
    }

    private companion object {
        const val STAGING = ".import-"
    }
}
