package dev.projectx.arcade

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class CarSoundTest {
    private val nes = File("Robot Hop.nes")
    private val gbc = File("Robot Hop.gbc")

    @Test fun eachGameKeepsItsOwnChoice() {
        val saved = mapOf("sound" to "PROMPT", "sound.NES-Robot Hop.nes" to "PHONE")
        assertEquals(CarSound.PHONE, chooseCarSound(nes, saved::get))
        assertEquals(CarSound.PROMPT, chooseCarSound(gbc, saved::get))
        assertEquals(CarSound.PROMPT, chooseCarSound(null, saved::get))
    }

    @Test fun missingOrUnknownChoicesFallBack() {
        assertEquals(CarSound.CAR, chooseCarSound(nes) { null })
        val saved = mapOf("sound" to "PHONE", "sound.NES-Robot Hop.nes" to "OLD")
        assertEquals(CarSound.PHONE, chooseCarSound(nes, saved::get))
    }
}
