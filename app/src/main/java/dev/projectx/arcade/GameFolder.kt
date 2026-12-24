package dev.projectx.arcade

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipException

/** A file in the games folder, as the folder reported it. */
internal data class FolderEntry(val id: String, val name: String, val size: Long, val modified: Long) {
    /** A file that changes gets a new key, so it is copied again. */
    val key get() = listOf(id, size, modified).joinToString("\t") { it.toString().replace('\t', ' ').replace('\n', ' ') }

    companion object {
        /** Games, and ZIPs that may hold them. */
        fun wanted(name: String) = name.endsWith(".zip", ignoreCase = true) && !name.startsWith('.') ||
            importName(name)?.let { file -> Console.entries.any { it.available && File(file).extension.lowercase() in it.extensions } } == true
    }
}

/**
 * The files already taken from the games folder. Each is copied once, so a game deleted from the
 * library stays deleted even while it is still in the folder.
 */
internal class FolderRecord(private val file: File) {
    private val seen = if (file.isFile) file.readLines().toMutableSet() else mutableSetOf()

    fun isNew(entry: FolderEntry) = entry.key !in seen

    fun remember(entry: FolderEntry) {
        if (seen.add(entry.key)) file.appendText(entry.key + "\n")
    }

    fun clear() {
        seen.clear()
        file.delete()
    }
}

private val trackNumber = Regex("""\s*\(Track \d+\)$""", RegexOption.IGNORE_CASE)

/** The same for a .cue sheet and its tracks, which are only worth adding together. */
internal fun discSet(name: String): String {
    val extension = name.substringAfterLast('.').lowercase()
    return if (extension != "cue" && extension != "bin") name
        else name.substringBeforeLast('.').replace(trackNumber, "").lowercase()
}

/** What one look through the games folder did. */
internal data class FolderScan(
    val added: List<File> = emptyList(),
    /** Files that were too large or damaged. They aren't tried again. */
    val skipped: Int = 0,
    /** Games left out because they would go over the user's space limit. They are tried again next time. */
    val over: Int = 0,
    /** The folder couldn't be read, or an import failed part way, such as when the phone is full. */
    val failed: Boolean = false,
    /** Android no longer lets BitCaster open the folder, so it was forgotten. */
    val lost: Boolean = false,
)

/**
 * A folder the user picked once. BitCaster keeps read access to that folder only, and copies in
 * new games from it, including those in subfolders and ZIPs. Nothing in the folder is changed.
 */
internal object GameFolder {
    private const val PREFS = "games_folder"
    private const val MAX_DEPTH = 4
    private const val MAX_FILES = 5000
    private val scanning = AtomicBoolean()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun record(context: Context) = FolderRecord(File(context.filesDir, "games-folder-record"))

    fun uri(context: Context): Uri? = prefs(context).getString("uri", null)?.let(Uri::parse)
    fun name(context: Context): String? = prefs(context).getString("name", null)

    /** Where the folder picker opens: the current folder, or Download. The top of storage can't be used and can come up empty. */
    fun start(context: Context): Uri = uri(context)?.let {
        DocumentsContract.buildDocumentUriUsingTree(it, DocumentsContract.getTreeDocumentId(it))
    } ?: document("primary:Download")

    /**
     * Makes Download/BitCaster and returns where to open the picker, so the user only has to allow it. Android 10
     * doesn't let an app make it this way, so the picker opens in Download there. Call on [Games.io].
     */
    fun create(context: Context): Uri {
        @Suppress("DEPRECATION") // Making a folder in Download needs no permission from Android 11.
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "BitCaster")
        return if (folder.isDirectory || folder.mkdirs()) document("primary:Download/BitCaster") else start(context)
    }

    private fun document(id: String) = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", id)

    /** Call on [Games.io]. A new folder starts a new record, so everything in it is looked at. */
    fun use(context: Context, tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val old = uri(context)
        if (old != null && old != tree) release(context, old)
        record(context).clear()
        prefs(context).edit()
            .putString("uri", tree.toString())
            .putString("name", folderName(context, tree) ?: "games")
            .apply()
    }

    /** Call on [Games.io]. Games already copied stay in the library. */
    fun forget(context: Context) {
        uri(context)?.let { release(context, it) }
        record(context).clear()
        prefs(context).edit().clear().apply()
    }

    private fun release(context: Context, tree: Uri) {
        runCatching { context.contentResolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** Copies of [games] saved into the folder aren't new, or a game deleted next would come straight back. Call on [Games.io]. */
    fun ignore(context: Context, games: List<File>) {
        val tree = uri(context) ?: return
        val entries = mutableListOf<FolderEntry>()
        list(context, tree, DocumentsContract.getTreeDocumentId(tree), 0, entries)
        val record = record(context)
        // The picker may have added a number to the name.
        entries.filter { entry -> games.any { entry.size == it.length() && entry.name.startsWith(it.nameWithoutExtension) } }
            .forEach(record::remember)
    }

    /** Copies in what is new in the folder. Call on [Games.io]. Returns null when there is no folder or a look is under way. */
    fun scan(context: Context): FolderScan? {
        val tree = uri(context) ?: return null
        if (!scanning.compareAndSet(false, true)) return null
        try {
            if (context.contentResolver.persistedUriPermissions.none { it.uri == tree && it.isReadPermission }) {
                forget(context)
                return FolderScan(lost = true)
            }
            val entries = try {
                mutableListOf<FolderEntry>().also {
                    list(context, tree, DocumentsContract.getTreeDocumentId(tree), 0, it)
                }.sortedBy { it.name.lowercase() }
            } catch (e: SecurityException) {
                forget(context)
                return FolderScan(lost = true)
            } catch (e: Exception) {
                // An SD card that was taken out, for example. Try again next time.
                return FolderScan(failed = true)
            }
            val record = record(context)
            val library = Games.dir(context)
            val added = mutableListOf<File>()
            var skipped = 0
            fun named(name: String) = listOf(File(library, name), File(File(library, Console.PS2_FOLDER), name))
            // The same game added another way isn't copied twice.
            fun added(entry: FolderEntry) = importName(entry.name)?.let(::named).orEmpty()
                .any { it.isFile && it.length() == entry.size }
            val limit = Storage.limit(context)
            var used = if (limit > 0) Storage.used(context) else 0
            val needs = if (limit > 0) entries.filter { record.isNew(it) && !added(it) }.groupBy { discSet(it.name) }
                .mapValues { (_, set) -> set.sumOf { it.size.coerceAtLeast(0) } } else emptyMap()
            val fits = mutableMapOf<String, Boolean>()
            for (entry in entries) {
                if (!record.isNew(entry)) continue
                if (added(entry)) {
                    record.remember(entry)
                    continue
                }
                // A PSP ISO that is already here as a CSO takes no more space.
                val converted = entry.name.endsWith(".iso", true) && File(library, entry.name.dropLast(4) + ".cso").isFile
                if (limit > 0 && !converted) {
                    val set = discSet(entry.name)
                    if (!fits.getOrPut(set) { used + (needs[set] ?: 0) <= limit }) continue
                }
                try {
                    val document = DocumentsContract.buildDocumentUriUsingTree(tree, entry.id)
                    // There may be nobody to ask, so a disc that could be either is PlayStation. The library can move it.
                    val ps2 = DiscCheck.isPs2(entry.name) { context.contentResolver.openInputStream(document) } == true
                    val input = context.contentResolver.openInputStream(document) ?: continue
                    val games = input.use { GameImport(library).add(entry.name, it, entry.size.takeIf { size -> size > 0 }, ps2) }
                    added += games
                    used += games.sumOf(File::length)
                    record.remember(entry)
                } catch (e: FileNotFoundException) {
                    // Moved or deleted since the folder was listed.
                } catch (e: java.nio.file.FileAlreadyExistsException) {
                    // A PSP ISO becomes a CSO, and PS2 files live in their own directory.
                    record.remember(entry)
                } catch (e: IOException) {
                    // A disc for another system must not block later files on every scan.
                    if (e !is ImportTooLarge && e !is ZipException && e !is InvalidPspImage &&
                        e !is InvalidPs2Image && e !is java.io.EOFException) {
                        return FolderScan(added, skipped, fits.count { !it.value }, failed = true)
                    }
                    record.remember(entry)
                    skipped++
                }
            }
            return FolderScan(added, skipped, fits.count { !it.value })
        } finally {
            scanning.set(false)
        }
    }

    private fun list(context: Context, tree: Uri, parent: String, depth: Int, out: MutableList<FolderEntry>) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
        val folders = mutableListOf<String>()
        context.contentResolver.query(children, columns, null, null, null)?.use { row ->
            while (row.moveToNext() && out.size < MAX_FILES) {
                val id = row.getString(0) ?: continue
                val name = row.getString(1) ?: continue
                if (row.getString(2) == Document.MIME_TYPE_DIR) {
                    if (depth < MAX_DEPTH && !name.startsWith('.')) folders += id
                } else if (FolderEntry.wanted(name)) {
                    out += FolderEntry(id, name, if (row.isNull(3)) -1 else row.getLong(3),
                        if (row.isNull(4)) 0 else row.getLong(4))
                }
            }
        }
        for (folder in folders) if (out.size < MAX_FILES) list(context, tree, folder, depth + 1, out)
    }

    private fun folderName(context: Context, tree: Uri): String? = runCatching {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(root, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()
}
