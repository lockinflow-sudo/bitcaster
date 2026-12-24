package dev.projectx.arcade

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameFolderTest {
    @get:Rule val temp = TemporaryFolder()
    private val file get() = File(temp.root, "record")

    @Test fun eachFileIsTakenOnceAcrossRestarts() {
        val game = FolderEntry("primary:Games/One.nes", "One.nes", 40, 1000)
        val record = FolderRecord(file)
        assertTrue(record.isNew(game))
        record.remember(game)
        record.remember(game)
        assertFalse(record.isNew(game))
        // Still remembered after the app restarts, so a deleted game isn't copied back.
        assertFalse(FolderRecord(file).isNew(game))
        assertEquals(1, file.readLines().size)
    }

    @Test fun aChangedFileIsTakenAgain() {
        val record = FolderRecord(file)
        record.remember(FolderEntry("id", "One.nes", 40, 1000))
        assertTrue(record.isNew(FolderEntry("id", "One.nes", 41, 1000)))
        assertTrue(record.isNew(FolderEntry("id", "One.nes", 40, 2000)))
    }

    @Test fun oddDocumentIdsStayOnOneLine() {
        val odd = FolderEntry("a\tb\nc", "One.nes", 1, 1)
        FolderRecord(file).remember(odd)
        assertEquals(1, file.readLines().size)
        assertFalse(FolderRecord(file).isNew(odd))
    }

    @Test fun clearingForgetsEverything() {
        val game = FolderEntry("id", "One.nes", 1, 1)
        val record = FolderRecord(file).apply { remember(game) }
        record.clear()
        assertTrue(record.isNew(game))
        assertTrue(FolderRecord(file).isNew(game))
    }

    @Test fun optionalImagesAreOnlyScannedWhenSupported() {
        assertEquals(BuildConfig.PSP || BuildConfig.PS2, FolderEntry.wanted("Game.iso"))
        assertEquals(BuildConfig.PSP || BuildConfig.PS2, FolderEntry.wanted("Game.CSO"))
        assertEquals(BuildConfig.PS2, FolderEntry.wanted("Homebrew.elf"))
        assertTrue(FolderEntry.wanted("Original.chd"))
    }

    @Test fun onlyGamesAndZipsAreWanted() {
        for (name in listOf("One.nes", "Two.GBA", "Disc.cue", "Track 1.bin", "Pack.zip", "Pack.ZIP")) {
            assertTrue(name, FolderEntry.wanted(name))
        }
        for (name in listOf("photo.jpg", "notes.txt", ".hidden.zip", ".One.nes", "zip")) {
            assertFalse(name, FolderEntry.wanted(name))
        }
    }
}
