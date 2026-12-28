package dev.projectx.arcade

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryTest {
    @get:Rule val temp = TemporaryFolder()

    private fun game(name: String, played: Long = 0L): LibraryGame {
        val files = GameFiles(temp.root, temp.newFile(name))
        if (played != 0L) {
            files.auto.parentFile!!.mkdirs()
            files.auto.writeText("state")
            assertTrue(files.auto.setLastModified(played))
        }
        return LibraryGame(files)
    }

    @Test fun dashboardListsEveryGameByLastPlayed() {
        val old = game("Arcade.sfc", 10000)
        val recent = game("Solo.gba", 50000)
        val fresh = listOf(game("A.nes"), game("B.nes"))
        val all = (fresh.reversed() + old + recent).recent()
        assertEquals(listOf(recent, old) + fresh, all)
        // L1 and R1 only stop at systems with games.
        assertEquals(listOf(null, Console.NES, Console.SNES, Console.GBA).toSet(), all.systems().toSet())
        assertEquals(null, all.systems().first())
        assertEquals(4, all.systems().size)
    }

    @Test fun hostingIncludesResumeGameAndSkipsHandhelds() {
        val recent = game("Robot Hop.nes", 50000)
        val other = game("Arcade.sfc")
        val single = listOf(game("Solo.gbc"), game("Solo.gba"), game("Solo.gb"))
        assertTrue(single.hostGames().isEmpty())
        assertEquals(listOf(recent, other), (single + other + recent).hostGames())
    }

    @Test fun mixedLibraryOrdersByTitleAndDisambiguatesConsoles() {
        val gb = game("Golf.gb")
        val color = game("Golf.gbc")
        val nes = game("Golf.nes")
        val bike = game("excitebike.NES")
        val games = listOf(nes, color, gb, bike)
        assertEquals(listOf(bike, gb, color, nes), games.page(null).shelf)
        assertEquals(listOf("GB", "GBC", "NES"), listOf(gb, color, nes).map { it.badge })
        assertEquals(listOf(gb, color), games.page(Console.GAME_BOY).shelf)
        assertNull(games.page(Console.NES).resume)
        assertTrue(games.page(null, "nes").shelf.isEmpty())
    }

    @Test fun resumeTracksTheNewestSaveInEachSystemAndExcludesOnlyThatFile() {
        val latest = game("Summit.gbc", 50000)
        val nes = game("Night Run.nes", 20000)
        val older = game("Golf.gb", 20000)
        val a = game("A.nes")
        val games = listOf(nes, a, latest, older)
        assertEquals(LibraryPage(latest, listOf(a, older, nes)), games.page(null))
        assertEquals(LibraryPage(nes, listOf(a)), games.page(Console.NES))
        assertEquals(LibraryPage(latest, listOf(older)), games.page(Console.GAME_BOY))
        assertEquals(LibraryPage(nes, emptyList()), listOf(nes).page(null))
    }

    @Test fun searchIncludesSlottedGamesAndIgnoresCarouselSelection() {
        val gb = game("Golf.gb", 50000)
        val nes = game("Golf.nes", 20000)
        val games = listOf(nes, gb, game("Summit.gb"))
        assertEquals(LibraryPage(null, listOf(gb, nes)), games.page(Console.NES, " oLf "))
        assertEquals(3, games.page(Console.GAME_BOY, "").shelf.size)
    }

    @Test fun closingTagsMoveOutOfTheTitle() {
        assertEquals("Pokemon - FireRed Version" to listOf("USA, Europe", "Rev 1"),
            splitTags("Pokemon - FireRed Version (USA, Europe) (Rev 1)"))
        assertEquals("Super Bomberman 5" to listOf("J", "!"), splitTags("Super Bomberman 5 (J) [!]"))
        assertEquals("Game (Beta) Two" to emptyList<String>(), splitTags("Game (Beta) Two"))
        assertEquals("(USA)" to emptyList<String>(), splitTags("(USA)"))
    }
}
