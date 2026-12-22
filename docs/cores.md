# Emulator cores

BitCaster runs games with five libretro cores. They aren't stored in the repo. `scripts/fetch-cores.sh` downloads them from our `cores-3` release and checks them against [cores.sha256](../scripts/cores.sha256).

| Core | Plays | Source | License |
| --- | --- | --- | --- |
| FCEUmm | NES | [libretro-fceumm at `fb919fb`](https://github.com/libretro/libretro-fceumm/tree/fb919fb6fa881aaa6279b765d480220579e5c606) | GPL-2.0 or later |
| Gambatte | Game Boy, Game Boy Color | [gambatte-libretro at `b14881d`](https://github.com/libretro/gambatte-libretro/tree/b14881d382d251c75dcf465ccc9e0f1e1bb39ca9) | GPL-2.0 |
| Snes9x 1.63 | SNES | [snes9x at `af870e0`](https://github.com/libretro/snes9x/tree/af870e0e46e02c64818d02db221040cc06d4aafc) | [Snes9x license](https://github.com/libretro/snes9x/blob/af870e0e46e02c64818d02db221040cc06d4aafc/LICENSE): free for non-commercial use only |
| mGBA 0.11-dev | Game Boy Advance | [mgba at `0756cfb`](https://github.com/libretro/mgba/tree/0756cfb071bf1031b60777cfa02efa360a015c32) | MPL-2.0 |
| PCSX ReARMed r26 | PlayStation | [pcsx_rearmed at `e18c574`](https://github.com/libretro/pcsx_rearmed/tree/e18c57469424764a191275868fa292da5899cb42) | GPL-2.0 |

The files are unmodified builds from the [libretro buildbot](https://buildbot.libretro.com/nightly/android/latest/), renamed with a `lib` prefix so Android installs them. The commits above come from the version text inside each file. BitCaster loads them through [LibretroDroid 0.14.0](https://github.com/Swordfish90/LibretroDroid/tree/0.14.0), which is GPL-3.0.

## Snes9x is non-commercial

Snes9x may be used and shared for free, but not commercially. That includes charging for it, selling it in a bundle or using it to promote a product. Its license has to come with every copy. The app shows it, with every other license, in **Settings → Help and about → Licenses**.

The texts are in [assets/licenses](../app/src/main/assets/licenses) and the list is in `Licenses.kt`. When you add or update a core or library, update both.

## 32-bit tablets

Some older tablets, such as the Fire 7, only run 32-bit ARM apps. Releases don't support them, but you can build for one:

1. Download the `armeabi-v7a` build of each core from the [libretro buildbot](https://buildbot.libretro.com/nightly/android/latest/armeabi-v7a/).
2. Unzip them into `app/src/main/jniLibs/armeabi-v7a/` and add the `lib` prefix, to match the names in `arm64-v8a`.
3. Build with `./gradlew :app:assembleDebug -Parm32`.

These cores aren't in our release, so `scripts/fetch-cores.sh` doesn't download or check them.

## Updating a core

1. Download the new builds for `arm64-v8a` and `x86_64`.
2. Test importing, playing, saving and resuming on a device.
3. Publish them, with their source, in a new `cores-N` release. Name each file `<abi>-<library>.so`.
4. Update `scripts/cores.sha256`, the address in `scripts/fetch-cores.sh` and the commits above together.

Never change the files in an existing release. Older versions of BitCaster depend on them.

## Game Boy Advance BIOS

mGBA has a built-in replacement BIOS, so GBA games run without one. BitCaster doesn't come with a real BIOS and never downloads one.

## PlayStation BIOS

PCSX ReARMed has a built-in replacement BIOS, so PlayStation games run without one. A few games need a real BIOS. BitCaster doesn't come with one and never downloads one. It's copyrighted, so it has to be copied from a console you own.
