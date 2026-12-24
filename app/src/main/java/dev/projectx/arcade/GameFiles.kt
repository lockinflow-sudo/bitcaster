package dev.projectx.arcade

import java.io.File
import java.security.MessageDigest

enum class Console(
    val label: String,
    val core: String,
    val extensions: Set<String>,
    val aspect: Float,
    /** Vertical displacement of each face button in button diameters. */
    val buttonRise: Float,
    val style: PadStyle = PadStyle.TWO,
    /** Disc images are far bigger than cartridges. */
    val disc: Boolean = false,
) {
    // The enum names are part of save filenames. Never rename one.
    NES("NES", "libfceumm_libretro_android.so", setOf("nes", "fds", "unf", "unif"), 4f / 3, .32f),
    GAME_BOY("Game Boy", "libgambatte_libretro_android.so", setOf("gb", "gbc", "dmg"), 10f / 9, .32f),
    SNES("SNES", "libsnes9x_libretro_android.so", setOf("sfc", "smc"), 4f / 3, 0f, PadStyle.SNES),
    // A .cue sheet is the game and its .bin tracks sit beside it. A lone .bin plays games with one track.
    PLAYSTATION("PlayStation", "libpcsx_rearmed_libretro_android.so", setOf("chd", "pbp", "cue", "bin"), 4f / 3, 0f,
        PadStyle.PLAYSTATION, disc = true),
    GBA("GBA", "libmgba_libretro_android.so", setOf("gba"), 3f / 2, .32f, PadStyle.GBA),
    PSP("PSP", "libppsspp_libretro_android.so", setOf("iso", "cso"), 480f / 272, 0f, PadStyle.PSP, disc = true),
    PS2("PlayStation 2", "libplay_libretro_android.so", setOf("elf", "iso", "chd", "cso"), 4f / 3, 0f,
        PadStyle.PS2, disc = true);

    val handheld get() = this == GAME_BOY || this == GBA || this == PSP
    val hardware get() = this == PSP || this == PS2
    val available get() = when (this) {
        PSP -> BuildConfig.PSP
        PS2 -> BuildConfig.PS2
        else -> true
    }

    // Large states stall emulation during serialization. Pause and display handoffs still capture immediately.
    internal val recoveryIntervalMs get() = when (this) {
        PSP, PS2 -> 0L // Explicit, background and handoff saves only. Never poll large GPU states.
        PLAYSTATION, SNES, GBA -> 15_000L
        NES, GAME_BOY -> 3_000L
    }

    /** Four-button systems are played in landscape only. */
    val landscape get() = style.diamond

    companion object {
        // PS1 and PSP already own .chd and .iso/.cso in the original library.
        const val PS2_FOLDER = ".ps2"
        fun forFile(file: File): Console? {
            val ext = file.extension.lowercase()
            if (file.parentFile?.name == PS2_FOLDER) return PS2.takeIf { ext in it.extensions }
            return entries.firstOrNull { ext in it.extensions }
        }
    }
}

/**
 * The .bin tracks a .cue sheet names, without folders. Empty for anything else. Only .bin files count,
 * so a sheet can never hide or delete another game.
 */
fun cueTracks(cue: File): List<String> {
    if (!cue.extension.equals("cue", true) || !cue.isFile || cue.length() > 64 * 1024) return emptyList()
    return cue.readLines().mapNotNull { line ->
        val text = line.trim()
        if (!text.startsWith("FILE ", ignoreCase = true)) return@mapNotNull null
        val rest = text.substring(5).trim()
        val name = if (rest.startsWith('"')) rest.substring(1).substringBefore('"') else rest.substringBefore(' ')
        name.substringAfterLast('/').substringAfterLast('\\').takeIf { it.endsWith(".bin", ignoreCase = true) }
    }.distinct()
}

/** Tracks that belong to a .cue sheet in the same folder. They aren't games of their own. */
fun tracksIn(games: List<File>): Set<String> = games.flatMap(::cueTracks).toSet()

fun importName(path: String): String? {
    val name = path.substringAfterLast('/').substringAfterLast('\\')
    return name.takeIf {
        it.isNotBlank() && !it.startsWith('.') && '\u0000' !in it &&
            it.toByteArray().size <= 255 && Console.forFile(File(it)) != null
    }
}

fun saveKey(game: File): String {
    val console = requireNotNull(Console.forFile(game))
    val name = game.name
    // Reserve room for the suffix and temporary file even at the filesystem's name limit.
    val id = if (name.toByteArray().size <= 220) name else
        MessageDigest.getInstance("SHA-256").digest(name.toByteArray()).joinToString("") { "%02x".format(it) }
    return "${console.name}-$id"
}

class GameFiles(private val root: File, val game: File) {
    private val key = File(File(root, "v2"), saveKey(game))
    private fun slot(ext: String) = File("${key.path}.$ext")
    val sram = slot("srm")
    val quick = slot("state")
    val auto = slot("auto")
    val handoff = slot("handoff")
    val art = slot("jpg")

    /** The game's own files: one file, or a .cue sheet and the tracks it has. */
    internal fun parts() = listOf(game) + cueTracks(game).filter { it != game.name }.map { File(game.parentFile, it) }.filter(File::isFile)
    internal fun saveBytes() = listOf(sram, quick, auto, handoff, art).sumOf(File::length)

    // A 0.1 save has no console info. Preserve a copy for every matching ROM before removing it.
    fun migrate(library: List<File>) {
        key.parentFile!!.mkdirs()
        if (Console.forFile(game)?.hardware == true) return
        for (ext in listOf("srm", "state")) {
            val old = File(root, "${game.nameWithoutExtension}.$ext")
            if (!old.isFile) continue
            val matches = library.filter { it.nameWithoutExtension == game.nameWithoutExtension && Console.forFile(it)?.hardware != true }
            for (other in matches) {
                val target = GameFiles(root, other).slot(ext)
                if (!target.exists()) target.replaceBytes(old.readBytes())
            }
            if (matches.isNotEmpty()) old.delete()
        }
    }

    fun delete() {
        for (file in listOf(quick, auto, sram, handoff, art)) {
            check(!file.exists() || file.delete())
        }
        // Keep a track that another .cue sheet still uses.
        val folder = game.parentFile
        val others = folder?.listFiles()?.filter { it != game && it.extension.equals("cue", true) }.orEmpty()
        val shared = tracksIn(others)
        val tracks = cueTracks(game).filter { it !in shared && it != game.name }.map { File(folder, it) }
        check(game.delete())
        for (track in tracks) check(!track.exists() || track.delete())
    }
}

fun File.replaceBytes(bytes: ByteArray) = replaceFile { it.writeBytes(bytes) }

internal fun File.replaceFile(write: (File) -> Unit) {
    val temp = File(parentFile, "$name.tmp")
    try {
        write(temp)
        check(temp.renameTo(this))
    } finally {
        temp.delete()
    }
}
