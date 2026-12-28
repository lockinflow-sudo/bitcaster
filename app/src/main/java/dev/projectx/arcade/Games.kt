package dev.projectx.arcade

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher

/** A file to import. [ps2] is null when only the user can say whether it is a PlayStation or a PS2 game. */
internal data class PickedGame(val uri: Uri, val name: String, val ps2: Boolean?, val size: Long = 0)

/** Games are copied into the app's own folder so the emulator can open them by path. */
object Games {
    fun dir(context: Context) = File(context.filesDir, "roms").apply { mkdirs() }
    fun saves(context: Context) = File(context.filesDir, "saves").apply { mkdirs() }
    fun system(context: Context) = File(context.filesDir, "system").apply { mkdirs() }

    fun list(context: Context): List<File> {
        val root = dir(context)
        val files = root.listFiles().orEmpty().filter { it.isFile && Console.forFile(it)?.available == true }.toMutableList()
        if (BuildConfig.PS2) File(root, Console.PS2_FOLDER).listFiles().orEmpty()
            .filterTo(files) { it.isFile && Console.forFile(it) == Console.PS2 }
        val tracks = tracksIn(files)
        return files.filter { it.name !in tracks }.sortedBy { it.name.lowercase() }
    }

    /** Every game with its save details, last played first. */
    internal fun library(context: Context) = list(context).map { LibraryGame(files(context, it)) }.recent()

    // Serialization, migration and deletion share one ordered queue across activity recreations.
    val io = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    fun files(context: Context, game: File) = GameFiles(saves(context), game)

    /**
     * Copies a picked file in. A .zip is unpacked: every game inside it this build can run is added.
     * Returns the games added (empty when there was nothing playable). Throws if the import fails, adding nothing.
     */
    fun import(context: Context, uri: Uri, ps2: Boolean = false, progress: (String, Int) -> Unit = { _, _ -> }): List<File> {
        val (name, length) = describe(context, uri) ?: return emptyList()
        val input = context.contentResolver.openInputStream(uri) ?: return emptyList()
        return input.use { GameImport(dir(context), progress = progress).add(name, it, length, ps2) }
    }

    /** Works out a picked file's system before it is copied. An unreadable file is left for [import] to report. */
    internal fun check(context: Context, uri: Uri): PickedGame = runCatching {
        val (name, size) = describe(context, uri) ?: ("" to null)
        PickedGame(uri, name, DiscCheck.isPs2(name) { context.contentResolver.openInputStream(uri) }, size ?: 0)
    }.getOrDefault(PickedGame(uri, "", false))

    private fun describe(context: Context, uri: Uri): Pair<String, Long?>? {
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return context.contentResolver.query(uri, columns, null, null, null)?.use {
            if (!it.moveToFirst()) return null
            val size = it.getColumnIndex(OpenableColumns.SIZE)
            val bytes = if (size >= 0 && !it.isNull(size)) it.getLong(size).takeIf { n -> n > 0 } else null
            (it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) ?: return null) to bytes
        }
    }
}
