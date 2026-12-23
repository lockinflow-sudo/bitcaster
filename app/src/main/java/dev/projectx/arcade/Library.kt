package dev.projectx.arcade

/** Read the save metadata on the game I/O queue, never while typing or recycling a row. */
internal class LibraryGame(val files: GameFiles) {
    val title = files.game.nameWithoutExtension
    val sortTitle = title.lowercase()
    val console = requireNotNull(Console.forFile(files.game))
    val badge = when (console) {
        Console.NES -> "NES"
        Console.GAME_BOY -> if (files.game.extension.equals("gbc", true)) "GBC" else "GB"
        Console.SNES -> "SNES"
        Console.PLAYSTATION -> "PS1"
        Console.GBA -> "GBA"
        Console.PSP -> "PSP"
        Console.PS2 -> "PS2"
    }
    val lastPlayed = if (files.auto.isFile) files.auto.lastModified() else 0L
    val saved get() = lastPlayed > 0L
}

internal data class LibraryPage(val resume: LibraryGame?, val shelf: List<LibraryGame>)

/** A search includes every system and the seated game. Only real autosaves can occupy the slot. */
internal fun List<LibraryGame>.page(console: Console?, query: String? = null): LibraryPage {
    val text = query?.trim()
    val matches = filter {
        if (text != null) it.title.contains(text, ignoreCase = true)
        else console == null || console == it.console
    }.sortedWith(compareBy<LibraryGame> { it.sortTitle }.thenBy { it.files.game.name })
    val resume = if (text == null) matches.maxByOrNull { it.lastPlayed }?.takeIf { it.saved } else null
    return LibraryPage(resume, if (resume == null) matches else matches.filterNot { it === resume })
}
