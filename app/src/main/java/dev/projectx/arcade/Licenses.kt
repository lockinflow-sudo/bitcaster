package dev.projectx.arcade

/**
 * Everything BitCaster is built from, with the license that has to come with every copy. To add one, put its
 * text in assets/licenses and list it here.
 */
internal enum class License(val title: String, val about: String, val file: String) {
    BITCASTER("BitCaster", "GPL-3.0", "gpl-3.0.txt"),
    SNES9X("Snes9x", "SNES  ·  Non-commercial use only", "snes9x.txt"),
    FCEUMM("FCEUmm", "NES  ·  GPL-2.0 or later", "gpl-2.0.txt"),
    GAMBATTE("Gambatte", "Game Boy  ·  GPL-2.0", "gpl-2.0.txt"),
    PCSX("PCSX ReARMed", "PlayStation  ·  GPL-2.0", "gpl-2.0.txt"),
    MGBA("mGBA", "Game Boy Advance  ·  MPL-2.0", "mpl-2.0.txt"),
    PLAY("Play!", "PlayStation 2  ·  BSD 2-Clause", "play.txt"),
    PPSSPP("PPSSPP", "PSP  ·  GPL-2.0 or later", "gpl-2.0.txt"),
    LIBRETRODROID("LibretroDroid", "Runs the emulator cores  ·  GPL-3.0", "gpl-3.0.txt"),
    LIBRETRO("libretro-common", "Used by LibretroDroid  ·  MIT", "mit-libretro.txt"),
    APACHE("AndroidX, Kotlin, Oboe and ZXing", "App libraries, sound and QR codes  ·  Apache-2.0", "apache-2.0.txt");
}
