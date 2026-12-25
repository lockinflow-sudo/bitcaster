package dev.projectx.arcade

import android.content.pm.ActivityInfo
import java.io.File
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArcadeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun phoneTargetsFitAndStaySeparate() {
        for ((w, h) in listOf(320 to 568, 360 to 640, 360 to 800, 384 to 854, 412 to 915, 480 to 960, 768 to 1024)) {
            for (wide in listOf(false, true)) {
                val safe = if (wide) Box(36f, 24f, h - 60f, w - 44f) else Box(0f, 36f, w.toFloat(), h - 68f)
                val layout = checkBounds(safe)
                for (guests in 0..3) {
                    val area = layout.playerArea(guests)
                    assertTrue(area.contains(layout.bezel.x + 38f, layout.bezel.y + 12f))
                    assertTrue(area.right < layout.bezel.cx)
                    assertEquals(layout.screen.y, area.bottom, .01f)
                    assertTrue(area.right <= layout.bezel.right - 50)
                }
                assertTrue(layout.pad.w >= 150f - .01f || safe.h < 290)
                assertTrue(layout.a.w >= 64f - .01f || safe.h < 290)
                assertTrue(layout.b.w == layout.a.w)
                assertTrue(layout.select.y > layout.pad.bottom)
                assertTrue(layout.start.y > layout.b.bottom)
                assertEquals(safe.cx, layout.screen.cx, .01f)
                if (wide) assertEquals(safe.h - 32f, layout.bezel.h, .01f)
            }
        }
    }

    @Test fun faceButtonsFollowTheSystemInBothOrientations() {
        for (safe in listOf(Box(0f, 0f, 390f, 850f), Box(0f, 0f, 850f, 390f))) {
            val nes = PadLayout.fit(safe, Console.NES.aspect, buttonRise = Console.NES.buttonRise)
            val gb = PadLayout.fit(safe, Console.GAME_BOY.aspect, buttonRise = Console.GAME_BOY.buttonRise)
            // Both slope like the Game Boy: A high on the right, B low on the left.
            assertTrue(nes.a.cy < nes.b.cy && nes.a.cx > nes.b.cx)
            assertTrue(gb.a.cy < gb.b.cy)
        }
    }

    @Test fun portraitScreenClearsTheScrewsWithSquareCornersAndNoInset() {
        // A OnePlus 8T with hidden bars: no top inset and corners Android reports as square.
        val top = Shell.clear(0f)
        for (aspect in listOf(4f / 3, 10f / 9)) {
            val l = checkBounds(Box(0f, 0f, 360f, 800f), aspect, top = top)
            assertTrue(l.bezel.y >= top - .01f)
        }
    }

    @Test fun resizingAndSplitScreen() {
        for (w in 220..1000 step 23) for (h in 200..1024 step 31) for (aspect in listOf(4f / 3, 10f / 9)) {
            checkBounds(Box(19f, 7f, w.toFloat(), h.toFloat()), aspect)
        }
    }

    @Test fun portraitScreenHugsTheGameAndRowsAreEven() {
        val safe = Box(0f, 40f, 412f, 915f - 88f)
        for (aspect in listOf(4f / 3, 10f / 9)) {
            val l = checkBounds(safe, aspect, top = 45f)
            assertEquals(aspect, l.screen.w / l.screen.h, .01f)
            assertTrue(l.screen.w >= 380f - .01f)
            assertTrue(l.bezel.y >= 45f)
            assertEquals(28f, l.select.y - l.pad.bottom, .01f)
            assertEquals(l.select.cx, l.pad.cx, .01f)
            assertHeader(l)
        }
    }

    @Test fun landscapeScreenFillsTheHeightAndColumnsMirror() {
        val window = Box(0f, 0f, 923f, 411f)
        val l = checkBounds(Box(52f, 52f, 923f - 52f, 411f - 52f - 24f), window = window)
        // Never wider than the picture; on this phone the columns cap it just short of 4:3.
        assertTrue(l.screen.w / l.screen.h <= 4f / 3 + .01f)
        assertTrue(l.screen.w >= 440f)
        assertEquals(14f, l.bezel.y, .01f)
        assertEquals(window.bottom - 14f, l.bezel.bottom, .01f)
        assertTrue(l.screen.h >= 340f)
        assertTrue(l.pad.w >= 150f)
        assertEquals(l.pad.cx, l.select.cx, .01f)
        assertHeader(l)
        assertEquals(l.pad.cx - l.bezel.x, l.bezel.right - l.start.cx, .01f)
    }

    @Test fun fourButtonPadsFitEverySizeInLandscape() {
        for (style in listOf(PadStyle.SNES, PadStyle.PLAYSTATION, PadStyle.PSP, PadStyle.PS2)) {
            for ((w, h) in listOf(320 to 568, 360 to 640, 360 to 800, 384 to 854, 412 to 915, 480 to 960, 768 to 1024)) {
                val safe = Box(36f, 24f, h - 60f, w - 44f)
                val l = checkBounds(safe, style = style, window = Box(0f, 0f, h.toFloat(), w.toFloat()))
                assertEquals(style.shoulders.size, l.shoulders.size)
                assertEquals(style.twinSticks, l.rightStick != null)
                assertHeader(l)
                if (style.analog) {
                    assertTrue(l.stick!!.w >= 48 * minOf(1f, (safe.h - 32) / 258))
                    assertTrue(l.stick.y > l.pad.bottom)
                } else assertNull(l.stick)
                val faces = listOf(l.x!!, l.a, l.b, l.y!!)
                // North, east, south, west around one centre, beside the screen.
                assertEquals(l.x.cx, l.b.cx, .01f)
                assertEquals(l.y.cy, l.a.cy, .01f)
                assertTrue(l.x.cy < l.a.cy && l.a.cx > l.x.cx && l.y.cx < l.x.cx)
                assertTrue(faces.all { it.x >= l.bezel.right })
                assertTrue(faces.all { it.w >= 48f - .01f } || safe.h < 290)
                for (shoulder in l.shoulders) assertTrue(shoulder.bottom <= minOf(l.pad.y, l.x.y))
                assertTrue(l.shoulders[0].cx < l.bezel.x && l.shoulders[1].cx > l.bezel.right)
                assertTrue(l.select.y > l.pad.bottom && l.start.y > l.b.bottom)
                if (style.twinSticks) assertTrue(l.stick!!.w >= 72f || safe.h < 340)
                assertEquals(h / 2f, l.screen.cx, .01f)
            }
        }
    }

    @Test fun landscapeStaysCentredBesideACameraCutout() {
        // An S24 Ultra held either way up, a phone with a deeper cutout, and a tablet with none.
        for ((window, cutout) in listOf(Box(0f, 0f, 832f, 384f) to 34f, Box(0f, 0f, 914f, 411f) to 52f,
            Box(0f, 0f, 960f, 600f) to 0f)) {
            for (style in PadStyle.entries) for (start in listOf(cutout, 0f)) {
                val safe = Box(start, 0f, window.w - cutout, window.h - 24f)
                val l = checkBounds(safe, window = window, style = style)
                assertEquals(window.cx, l.screen.cx, .01f)
                val faces = if (style.diamond) l.b.cx else (l.a.cx + l.b.cx) / 2
                assertEquals(l.pad.cx, window.w - faces, .01f)
                assertTrue(l.pad.w >= 150f - .01f)
            }
        }
    }

    @Test fun tabletsGiveTheirWidthToThePicture() {
        val phone = Box(0f, 0f, 832f, 384f)
        val tablet = Box(0f, 0f, 960f, 600f)
        val small = checkBounds(phone, window = phone, style = PadStyle.PLAYSTATION)
        val large = checkBounds(tablet, window = tablet, style = PadStyle.PLAYSTATION)
        assertTrue(large.screen.w >= 560f)
        assertTrue(large.screen.w / tablet.w > small.screen.w / phone.w)
    }

    @Test fun fourButtonPadsStillFitInPortraitAndSplitScreen() {
        for (style in listOf(PadStyle.SNES, PadStyle.PLAYSTATION, PadStyle.PS2)) {
            for (w in 220..1000 step 23) for (h in 200..1024 step 31) {
                val l = checkBounds(Box(19f, 7f, w.toFloat(), h.toFloat()), style = style)
                assertEquals(style.shoulders.size, l.shoulders.size)
                assertEquals(style.twinSticks, l.rightStick != null)
                if (l.wide) assertHeader(l)
                if (style.analog) {
                    assertTrue(l.stick!!.w > 0)
                    assertTrue(l.stick.y > l.pad.bottom)
                } else assertNull(l.stick)
            }
        }
    }

    @Test fun pspMatchesPs2LeftStickAndKeepsSelectRightOfStart() {
        fun compare(safe: Box, window: Box? = null) {
            val psp = checkBounds(safe, Console.PSP.aspect, window = window, style = PadStyle.PSP)
            val ps2 = checkBounds(safe, Console.PS2.aspect, window = window, style = PadStyle.PS2)
            assertEquals(ps2.stick, psp.stick)
            assertNull(psp.rightStick)
            assertEquals(2, psp.shoulders.size)
            assertTrue(psp.start.right < psp.select.x)
            assertEquals(psp.start.cy, psp.select.cy, .01f)
            assertTrue(psp.start.x >= psp.bezel.cx && psp.start.y > psp.b.bottom)
        }
        for (w in 220..1000 step 23) for (h in 200..1024 step 31) {
            compare(Box(19f, 7f, w.toFloat(), h.toFloat()))
        }
        val phone = Box(0f, 0f, 832f, 384f)
        for (cutout in listOf(0f, 34f)) compare(Box(cutout, 24f, 798f, 336f), phone)
    }

    @Test fun gbaPadHasShouldersInBothOrientations() {
        for ((w, h) in listOf(320 to 568, 360 to 640, 360 to 800, 384 to 854, 412 to 915, 480 to 960, 768 to 1024)) {
            for (wide in listOf(false, true)) {
                val safe = if (wide) Box(36f, 24f, h - 60f, w - 44f) else Box(0f, 36f, w.toFloat(), h - 68f)
                val window = if (wide) Box(0f, 0f, h.toFloat(), w.toFloat()) else null
                val l = checkBounds(safe, Console.GBA.aspect, window = window, style = PadStyle.GBA)
                assertNull(l.x)
                assertNull(l.y)
                assertEquals(2, l.shoulders.size)
                // A high on the right, B low on the left, both under the shoulders.
                assertTrue(l.a.cy < l.b.cy && l.a.cx > l.b.cx)
                assertTrue(l.shoulders[0].cx < l.shoulders[1].cx)
                for (shoulder in l.shoulders) assertTrue(shoulder.bottom <= minOf(l.pad.y, l.a.y))
                assertTrue(l.select.y > l.pad.bottom && l.start.y > l.b.bottom)
            }
        }
        for (w in 220..1000 step 23) for (h in 200..1024 step 31) {
            checkBounds(Box(19f, 7f, w.toFloat(), h.toFloat()), Console.GBA.aspect, style = PadStyle.GBA)
        }
        assertFalse(Console.GBA.landscape)
        assertEquals(Console.GBA, Console.forFile(File("Game.GBA")))
        assertEquals(Console.GBA, Console.entries.first { it.style == PadStyle.GBA })
    }

    @Test fun onlyFourButtonSystemsAreLandscapeOnly() {
        assertFalse(Console.NES.landscape || Console.GAME_BOY.landscape)
        assertTrue(Console.SNES.landscape && Console.PLAYSTATION.landscape)
        assertEquals(Console.SNES, Console.forFile(File("Game.SFC")))
        assertEquals(Console.PLAYSTATION, Console.forFile(File("Disc 1.chd")))
        assertEquals(Console.PLAYSTATION, Console.forFile(File("Disc 1.cue")))
        assertEquals(Console.PLAYSTATION, Console.forFile(File("Disc 1.bin")))
    }

    @Test fun autoRotateNeverTurnsFourButtonPadsUpright() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, AutoRotate.orientation(false))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR, AutoRotate.orientation(true))
        for (on in listOf(false, true)) {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, AutoRotate.orientation(on, landscape = true))
        }
    }

    @Test fun everyLicenseHasItsText() {
        val texts = File("src/main/assets/licenses").listFiles()!!.filter { it.length() > 500 }.map { it.name }.toSet()
        val bundled = License.entries.filter { it != License.PLAY }.map { it.file }.toSet()
        assertEquals(texts, bundled)
        if (BuildConfig.PS2) assertTrue(File("../.tmp/ps2/License.txt").length() > 500)
    }

    @Test fun cueSheetsOwnTheirTracks() {
        val root = temp.newFolder()
        val games = temp.newFolder()
        val cue = File(games, "Game.cue").apply {
            writeText("FILE \"Game (Track 1).bin\" BINARY\n  TRACK 01 MODE2/2352\n" +
                "file \"..\\x\\Game (Track 2).bin\" BINARY\nFILE Other.nes BINARY\nFILE plain.bin BINARY\n")
        }
        assertEquals(listOf("Game (Track 1).bin", "Game (Track 2).bin", "plain.bin"), cueTracks(cue))
        val other = File(games, "Other.cue").apply { writeText("FILE \"plain.bin\" BINARY\n") }
        for (name in listOf("Game (Track 1).bin", "Game (Track 2).bin", "plain.bin", "Other.nes", "Lone.bin")) {
            File(games, name).writeText("data")
        }
        assertEquals(setOf("Game (Track 1).bin", "Game (Track 2).bin", "plain.bin"), tracksIn(games.listFiles()!!.toList()))
        GameFiles(root, cue).delete()
        // Shared tracks and other games stay.
        assertEquals(listOf("Lone.bin", "Other.cue", "Other.nes", "plain.bin"), games.list()!!.sorted())
        assertTrue(other.exists())
        assertEquals(emptyList<String>(), cueTracks(File(games, "Lone.bin")))
    }

    private fun assertHeader(l: PadLayout) {
        assertTrue(l.headerMenu)
        assertTrue(l.menu.x >= l.bezel.cx - .01f)
        assertEquals(l.bezel.right - l.castWidth, l.menu.right, .01f)
        assertEquals(l.screen.y, l.menu.bottom, .01f)
    }

    private fun checkBounds(
        safe: Box, aspect: Float = 4f / 3, top: Float = 0f, window: Box? = null, style: PadStyle = PadStyle.TWO,
    ): PadLayout {
        val layout = PadLayout.fit(safe, aspect, top, window,
            if (style.diamond) 0f else Console.NES.buttonRise, style)
        val targets = layout.controls + layout.screen
        val faces = if (style.diamond) listOfNotNull(layout.a, layout.b, layout.x, layout.y) else emptyList()
        for ((index, a) in targets.withIndex()) {
            // Touch targets keep 16dp from the edges. The screen may come within 8dp.
            // ••• in the bezel's header, like the cast key, may reach 10dp above the bezel.
            val header = layout.headerMenu && a === layout.menu
            val m = if (a === layout.screen || header) 7.99f else 15.99f
            // In landscape the screen may also use the window's height above and below the safe area.
            val tall = (a === layout.screen || header) && window != null && layout.wide
            assertTrue("$safe $a", a.w > 0 && a.h > 0 && a.x >= safe.x + m && a.right <= safe.right - m &&
                (if (tall) a.y >= window!!.y + (if (header) 4 else 14) && a.bottom <= window.bottom - 14
                    else if (header) a.y >= layout.bezel.y - 10.01f && a.bottom <= safe.bottom - m
                    else a.y >= safe.y + m && a.bottom <= safe.bottom - m))
            for (b in targets.drop(index + 1)) {
                // The four face keys are round: their circles and rings may not overlap, their boxes may.
                if (a in faces && b in faces) {
                    assertTrue("$safe $a and $b", hypot(a.cx - b.cx, a.cy - b.cy) >= a.w - .01f)
                    continue
                }
                assertTrue("$safe $a and $b", a.right <= b.x || b.right <= a.x || a.bottom <= b.y || b.bottom <= a.y)
            }
        }
        return layout
    }

    @Test fun fullNameAndConsoleIdentifySaves() {
        assertEquals("NES-Tetris.nes", saveKey(File("Tetris.nes")))
        assertEquals("GAME_BOY-Tetris.gb", saveKey(File("Tetris.gb")))
        assertEquals("SNES-Tetris.sfc", saveKey(File("Tetris.sfc")))
        assertEquals("PLAYSTATION-Tetris.chd", saveKey(File("Tetris.chd")))
        assertEquals("GBA-Tetris.gba", saveKey(File("Tetris.gba")))
        assertNotEquals(saveKey(File("Tetris.gbc")), saveKey(File("Tetris.gb")))
        assertTrue(saveKey(File("水".repeat(80) + ".gb")).toByteArray().size < 240)
    }

    @Test fun migrateBothGamesOnceAndDeleteOnlyOne() {
        val root = temp.newFolder()
        val games = listOf(temp.newFile("Tetris.gb"), temp.newFile("Tetris.nes"))
        val gb = GameFiles(root, games.first())
        val nes = GameFiles(root, games.last())
        File(root, "Tetris.srm").writeText("battery")
        File(root, "Tetris.state").writeText("progress")
        gb.migrate(games)
        assertEquals("progress", nes.quick.readText())
        assertEquals("battery", gb.sram.readText())
        nes.quick.writeText("new")
        nes.migrate(games)
        gb.auto.writeText("auto")
        gb.delete()
        assertFalse(gb.auto.exists() || gb.sram.exists() || gb.quick.exists() || gb.game.exists())
        assertEquals("new", nes.quick.readText())
        assertTrue(nes.game.exists())
    }

    @Test fun zipNamesAreFlattenedAndFiltered() {
        assertEquals("One.NES", importName("Games/One.NES"))
        assertEquals("Two.gbc", importName("..\\folder\\Two.gbc"))
        assertEquals("Three.gb", importName("../../Three.gb"))
        for (invalid in listOf("folder/", "._One.nes", ".gb", "readme.txt", "game.zip", "x\u0000.gb")) {
            assertNull(importName(invalid))
        }
    }
}
