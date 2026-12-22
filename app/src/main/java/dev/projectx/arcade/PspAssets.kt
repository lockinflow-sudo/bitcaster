package dev.projectx.arcade

import android.content.Context
import java.io.File
import java.util.zip.ZipInputStream

/** Unpack only the APK's own pinned system files. Never mix them with memory-stick saves. */
internal fun pspSystem(context: Context): File {
    val version = context.assets.open("psp.version").bufferedReader().use { it.readText().trim() }
    val root = File(Games.system(context), "psp-$version")
    val system = File(root, "PPSSPP")
    if (system.isDirectory) return root
    val stage = File(root, "unpacking")
    stage.deleteRecursively()
    check(stage.mkdirs())
    try {
        ZipInputStream(context.assets.open("psp.zip").buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val file = File(stage, entry.name)
                check(file.canonicalFile.startsWith(stage.canonicalFile))
                file.parentFile!!.mkdirs()
                file.outputStream().use { zip.copyTo(it) }
            }
        }
        check(File(stage, "compat.ini").isFile && stage.renameTo(system))
    } finally {
        stage.deleteRecursively()
    }
    return root
}
