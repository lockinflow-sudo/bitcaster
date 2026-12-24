package dev.projectx.arcade

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import java.io.File
import java.io.IOException

/** What one game takes up: its own files, and its saves, save states and picture. */
internal class GameSize(val game: LibraryGame, val gameBytes: Long, val saveBytes: Long) {
    val total get() = gameBytes + saveBytes
}

/** Reads each game's size. A track two .cue sheets share is counted once, so the sizes add up to the space used. */
internal fun measure(games: List<LibraryGame>): List<GameSize> {
    val counted = mutableSetOf<File>()
    return games.map { game ->
        GameSize(game, game.files.parts().filter(counted::add).sumOf(File::length), game.files.saveBytes())
    }
}

/** How much space games use, and the limit the user can set on it. */
internal object Storage {
    private const val GB = 1_000_000_000L
    /** Zero is no limit. */
    val choices = listOf(0L, 5 * GB, 10 * GB, 25 * GB, 50 * GB)

    private fun prefs(context: Context) = context.getSharedPreferences("storage", Context.MODE_PRIVATE)
    fun limit(context: Context) = prefs(context).getLong("limit", 0L)
    fun setLimit(context: Context, bytes: Long) = prefs(context).edit().putLong("limit", bytes).apply()

    /** Call on [Games.io]. */
    fun measure(context: Context) = measure(Games.list(context).map { LibraryGame(Games.files(context, it)) })
    fun used(context: Context) = measure(context).sumOf { it.total }
    fun free(context: Context) = context.filesDir.usableSpace

    fun size(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)
    /** A limit is a round number, so it reads 5 GB and not 5.0 GB. */
    fun limitSize(context: Context, bytes: Long) = if (bytes % GB == 0L) "${bytes / GB} GB" else size(context, bytes)

    /** Saves a one-file game to a document the user just made. Call on [Games.io]. A copy that fails is removed. */
    fun copyOut(context: Context, game: File, target: Uri, progress: (String, Int) -> Unit) =
        orRemove(context, target) { write(context, listOf(game to target), progress) }

    /** Saves a .cue game to a new folder inside [tree], so its track names stay as the sheet has them. */
    fun copyOut(context: Context, files: GameFiles, tree: Uri, progress: (String, Int) -> Unit) {
        val resolver = context.contentResolver
        fun make(parent: Uri, type: String, name: String) =
            DocumentsContract.createDocument(resolver, parent, type, name) ?: throw IOException("Couldn't create $name")
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val folder = make(root, DocumentsContract.Document.MIME_TYPE_DIR, files.game.nameWithoutExtension)
        orRemove(context, folder) {
            write(context, files.parts().map { it to make(folder, COPY_TYPE, it.name) }, progress)
        }
    }

    private fun orRemove(context: Context, made: Uri, work: () -> Unit) {
        try {
            work()
        } catch (e: Throwable) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, made) }
            throw e
        }
    }

    private fun write(context: Context, copies: List<Pair<File, Uri>>, progress: (String, Int) -> Unit) {
        val all = copies.sumOf { it.first.length() }.coerceAtLeast(1)
        val buffer = ByteArray(64 * 1024)
        var done = 0L
        for ((file, target) in copies) {
            val output = context.contentResolver.openOutputStream(target, "w") ?: throw IOException("Couldn't open the copy")
            var size = 0L
            output.use { out ->
                file.inputStream().use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        size += n
                        done += n
                        progress("Copying", (done * 100 / all).toInt())
                    }
                }
            }
            // The game may be deleted next, so check that all of it arrived. Some places can't say, and report -1.
            val written = context.contentResolver.openFileDescriptor(target, "r")?.use { it.statSize } ?: -1
            if (size != file.length() || (written >= 0 && written != size)) throw IOException("Incomplete copy")
        }
    }

    const val COPY_TYPE = "application/octet-stream"
}
