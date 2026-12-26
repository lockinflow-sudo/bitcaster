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
    /** The title without its closing tags, such as (USA), which go beside the system instead. */
    val name: String
    val details: String
    init {
        val (short, tags) = splitTags(title)
        name = short
        details = (listOf(badge) + tags).joinToString(" · ")
    }
    val lastPlayed = if (files.auto.isFile) files.auto.lastModified() else 0L
    val saved get() = lastPlayed > 0L
}

private val closingTags = Regex("""(\s*(\([^()]*\)|\[[^\[\]]*]))+\s*$""")
private val tag = Regex("""\(([^()]*)\)|\[([^\[\]]*)]""")

/** Splits "Game (USA) (Disc 1)" into "Game" and its tags. A name made only of tags stays whole. */
internal fun splitTags(title: String): Pair<String, List<String>> {
    val end = closingTags.find(title) ?: return title to emptyList()
    if (end.range.first == 0) return title to emptyList()
    return title.substring(0, end.range.first) to
        tag.findAll(end.value).map { it.groupValues[1] + it.groupValues[2] }.filter { it.isNotBlank() }.toList()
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

/** Hosting always includes the resume slot, regardless of the current shelf filter. */
internal fun List<LibraryGame>.hostGames() = filter { !it.console.handheld && it.console.available }.recent()

internal fun List<LibraryGame>.recent() = sortedWith(compareByDescending<LibraryGame> { it.lastPlayed }.thenBy { it.sortTitle })

/** The systems to step through with L1 and R1. Null is every system. */
internal fun List<LibraryGame>.systems(): List<Console?> = listOf(null) + Console.entries.filter { system -> any { it.console == system } }
