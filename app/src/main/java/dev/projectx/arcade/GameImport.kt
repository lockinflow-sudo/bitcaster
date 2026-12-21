package dev.projectx.arcade

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

/** Caps on what one import may write. A small ZIP can otherwise expand to fill the phone. */
internal data class ImportLimits(
    /** Cartridge games are a few MB at most; anything far bigger isn't one. */
    val game: Long = 32L * 1024 * 1024,
    /** A PlayStation disc is up to about 800 MB, a little less as a compressed image. */
    val disc: Long = 1024L * 1024 * 1024,
    val archive: Long = 128L * 1024 * 1024,
    val unpacked: Long = 256L * 1024 * 1024,
    val games: Int = 1000,
)

internal class ImportTooLarge : IOException("The import is over the size limit")

/**
 * Copies games into [library]. Everything is written to a staging folder first, so an import that fails
 * or goes over a limit adds nothing. Call from one thread at a time.
 */
internal class GameImport(private val library: File, private val limits: ImportLimits = ImportLimits()) {
    /** Returns the games added, empty when [input] holds nothing playable. */
    fun add(name: String, input: InputStream): List<File> {
        // A previous import may have been killed part way through.
        library.listFiles { file -> file.name.startsWith(STAGING) }?.forEach(File::deleteRecursively)
        val staging = File(library, STAGING + System.nanoTime())
        check(staging.mkdir())
        try {
            val games = File(staging, "games").apply { check(mkdir()) }
            if (name.endsWith(".zip", ignoreCase = true)) {
                val archive = File(staging, "archive")
                if (copy(input, archive, limits.archive) > limits.archive) throw ImportTooLarge()
                unpack(archive, games)
            } else importName(name)?.let { save(input, File(games, it)) }
            return games.listFiles().orEmpty().sortedBy { it.name }.mapNotNull { game ->
                File(library, game.name).takeIf(game::renameTo)
            }
        } finally {
            staging.deleteRecursively()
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
    private fun copy(input: InputStream, target: File, limit: Long): Long = target.outputStream().use { out ->
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (total <= limit) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            total += n
        }
        total
    }

    private companion object {
        const val STAGING = ".import-"
    }
}
