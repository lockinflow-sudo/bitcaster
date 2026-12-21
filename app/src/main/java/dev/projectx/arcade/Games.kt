package dev.projectx.arcade

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher

/** Games are copied into the app's own folder so the emulator can open them by path. */
object Games {
    fun dir(context: Context) = File(context.filesDir, "roms").apply { mkdirs() }
    fun saves(context: Context) = File(context.filesDir, "saves").apply { mkdirs() }
    fun system(context: Context) = File(context.filesDir, "system").apply { mkdirs() }

    fun list(context: Context): List<File> {
        val files = dir(context).listFiles().orEmpty().filter { Console.forFile(it) != null }
        val tracks = tracksIn(files)
        return files.filter { it.name !in tracks }.sortedBy { it.name.lowercase() }
    }

    // Serialization, migration and deletion share one ordered queue across activity recreations.
    val io = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    fun files(context: Context, game: File) = GameFiles(saves(context), game)

    /**
     * Copies a picked file in. A .zip is unpacked: every game inside it this build can run is added.
     * Returns the games added (empty when there was nothing playable). Throws if the import fails, adding nothing.
     */
    fun import(context: Context, uri: Uri): List<File> {
        val name = displayName(context, uri) ?: return emptyList()
        val input = context.contentResolver.openInputStream(uri) ?: return emptyList()
        return input.use { GameImport(dir(context)).add(name, it) }
    }

    private fun displayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
}
