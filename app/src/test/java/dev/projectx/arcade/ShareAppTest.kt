package dev.projectx.arcade

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ShareAppTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun namesMatchTheRelease() {
        assertEquals("BitCaster-0.3.0.apk", ShareApp.name("0.3.0", false))
        assertEquals("BitCaster-0.3.0-linked-play.apk", ShareApp.name("0.3.0", true))
    }

    @Test fun copiesOnceAndReplacesOldVersions() {
        val apk = folder.newFile("base.apk").apply { writeText("first"); setLastModified(1_000_000) }
        val dir = File(folder.root, "share")
        val first = ShareApp.copy(apk, dir, "BitCaster-1.apk")
        assertEquals("first", first.readText())

        // The same version again reuses the copy.
        first.setLastModified(2_000_000)
        ShareApp.copy(apk, dir, "BitCaster-1.apk")
        assertEquals(2_000_000, first.lastModified())

        // An update is copied again, and the old copy goes.
        apk.writeText("other")
        apk.setLastModified(3_000_000)
        assertEquals("other", ShareApp.copy(apk, dir, "BitCaster-2.apk").readText())
        assertEquals(listOf("BitCaster-2.apk"), dir.list()!!.toList())
    }

    @Test fun replacesAnUnfinishedCopy() {
        val apk = folder.newFile("base.apk").apply { writeText("whole") }
        val dir = folder.newFolder("share")
        File(dir, "BitCaster-1.apk").writeText("wh")
        assertEquals("whole", ShareApp.copy(apk, dir, "BitCaster-1.apk").readText())
    }
}
