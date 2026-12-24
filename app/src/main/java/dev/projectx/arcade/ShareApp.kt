package dev.projectx.arcade

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Sends this copy of BitCaster to another phone through Android's share menu. Games and saves aren't included. */
internal object ShareApp {
    private const val TYPE = "application/vnd.android.package-archive"
    private var busy = false

    val detail get() = "For a friend without it  ·  Android ${if (BuildConfig.LINKED_PLAY) 13 else 10} or newer"

    /**
     * The Dev build stays home: the released app can't update it. An app store can install BitCaster
     * in several pieces, and one of them alone won't run.
     */
    fun available(context: Context) =
        !BuildConfig.DEBUG && context.applicationInfo.splitSourceDirs.isNullOrEmpty()

    fun name(version: String, linked: Boolean) = "BitCaster-$version${if (linked) "-linked-play" else ""}.apk"

    /** Copies the installed [apk] to [dir] under [name], unless that copy is already there. */
    fun copy(apk: File, dir: File, name: String): File {
        val out = File(dir, name)
        if (out.length() == apk.length() && out.lastModified() >= apk.lastModified()) return out
        dir.deleteRecursively()
        if (!dir.mkdirs()) throw IOException("No folder")
        val part = File(dir, "$name.part")
        try {
            apk.copyTo(part)
            if (part.length() != apk.length() || !part.renameTo(out)) throw IOException("Incomplete copy")
        } finally {
            part.delete()
        }
        return out
    }

    fun share(owner: ComponentActivity) {
        if (busy) return
        busy = true
        owner.lifecycleScope.launch {
            try {
                // Android names the installed file base.apk, so the friend gets a copy with a name they'll recognise.
                val file = withContext(Dispatchers.IO) {
                    copy(File(owner.applicationInfo.sourceDir), File(owner.cacheDir, "share"),
                        name(BuildConfig.VERSION_NAME, BuildConfig.LINKED_PLAY))
                }
                val uri = FileProvider.getUriForFile(owner, "${owner.packageName}.share", file)
                val send = Intent(Intent.ACTION_SEND).setType(TYPE).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri(file.name, uri)
                owner.startActivity(Intent.createChooser(send, "Share BitCaster"))
            } catch (_: IOException) {
                owner.toast("Couldn’t prepare BitCaster to share. Check that there’s free space.")
            } catch (_: ActivityNotFoundException) {
                owner.toast("Sharing isn’t available on this device.")
            } finally {
                busy = false
            }
        }
    }
}
