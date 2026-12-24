<img src="design/bitcaster-icon.png" width="96" alt="BitCaster icon">

# BitCaster

**Bring your own ROMs. Play them on your Android device, or cast to a TV and use the device as the controller.**

**[See what it does](https://lockinflow-sudo.github.io/bitcaster/)**

![A game on a TV, with the phone beside it showing the controller](docs/images/cast-to-tv.png)

BitCaster plays NES, Game Boy, Game Boy Color, Game Boy Advance, SNES, PlayStation, PlayStation 2 and PSP games. You can use touch, a Bluetooth controller, tilt, or **Active Play**, which turns real jumping and running into button presses.

> BitCaster is an early project. It runs on Android phones and tablets, but we've only [tested a few devices](#tested-devices). [Tell us how it runs on yours](CONTRIBUTING.md).

<p align="center">
  <img src="docs/images/library.png" width="24%" alt="The game library, with cartridges on a shelf and a resume slot">
  <img src="docs/images/game-boy.png" width="24%" alt="A Game Boy Color game above the on-screen controls">
  <img src="docs/images/landscape.png" width="49%" alt="An NES game in landscape, with controls on both sides">
</p>
<p align="center"><sub>Real screens from the app, running small demo games made for these pictures. The TV and phone frames are drawn.</sub></p>

## Install

1. On your Android device, download the version for your Android:
   - **Android 13 or newer:** [BitCaster](https://github.com/lockinflow-sudo/bitcaster/releases/latest/download/BitCaster.apk). It includes [Linked Play](docs/playing.md#linked-play-preview), which shows the game on a second phone.
   - **Android 10 to 12:** [BitCaster for Android 10](https://github.com/lockinflow-sudo/bitcaster/releases/latest/download/BitCaster-Android-10.apk). It has everything except Linked Play.
2. Open it and allow installs from your browser if Android asks.
3. Open BitCaster and add a game.

To update later, tap the version number at the bottom of **Settings**. It opens the latest release in your browser. Install it over the top to keep your games and saves.

The Android 13 version asks for network access, to send the picture to the second phone over your Wi-Fi. The part that runs games can't use it. The Android 10 version never asks for it and also works on newer phones, so pick that one if you'd rather not allow it. Either installs over the other.

You need Android 10 or newer, a 64-bit ARM processor and a touchscreen. Most Android phones and tablets from recent years qualify. PSP and PlayStation 2 games need a fast phone. For older 32-bit tablets, you can [make your own build](docs/cores.md#32-bit-tablets).

## Bring your own ROMs

**BitCaster doesn't include games or link to any.** Use games you have the right to play, such as homebrew or your own backups.

Nothing to play yet? Try [Robot Hop](demo/README.md), a small test game we made for NES and Game Boy Color.

Tap **+ Add**, then **Choose files** to pick games, or **Use a games folder** to pick a folder of them. BitCaster adds the games in that folder and its subfolders, and each time you open the app it adds any new ones. On an empty library, **Set up games folder** makes a `Download/BitCaster` folder for you to put games in. You can also share a game to BitCaster, or open one with it, from a file manager or a download.

| System | Files |
| --- | --- |
| NES | `.nes` |
| Game Boy | `.gb` |
| Game Boy Color | `.gbc` |
| Game Boy Advance | `.gba` |
| SNES | `.sfc`, `.smc` |
| PlayStation | `.cue` with its `.bin` tracks (pick them together), `.bin`, `.chd`, `.pbp` |
| PSP | `.iso`, `.cso` |
| PlayStation 2 | `.iso`, `.chd`, `.cso`, `.elf` |
| Several games at once | `.zip` |

BitCaster copies each game into its own storage and leaves your original alone. A game you delete in BitCaster isn't added again from the games folder. **Uninstalling BitCaster deletes its copies and your saves.**

## Play on a TV

Tap the cast icon and choose your TV. The game moves to the TV and your device becomes the controller.

This uses Android's wireless display feature, called Smart View on Samsung devices and often Miracast elsewhere. Both your device and your TV need to support it, and some Android devices don't.

## Tested devices

| Device | TV | What works |
| --- | --- | --- |
| Samsung Galaxy S24 Ultra | Roku TV | Playing and casting |
| OnePlus 8T | Not tested | Playing |
| Amazon Fire 7 with LineageOS | Not tested | NES, with a 32-bit build |

Tried it on something else? [Send a device report](https://github.com/lockinflow-sudo/bitcaster/issues/new/choose) and we'll add it.

<p align="center">
  <img src="docs/images/tablet.png" width="49%" alt="Robot Hop on a tablet in landscape, with controls on both sides">
  <img src="docs/images/library-landscape.png" width="49%" alt="The game library on a tablet-sized screen in landscape">
</p>

## Make it fit your device

| If this feels wrong | Try this in Settings |
| --- | --- |
| Tilt drifts or feels slow | **Set neutral position**, then adjust sensitivity and dead zone |
| Jumps or steps are missed | Run the **Calibration wizard** in Active Play |
| Vibration is too weak or strong | Adjust **Rumble** and tap **Test vibration** |

Still not right? [Send a device report](CONTRIBUTING.md#report-how-your-device-works), or change the code and send us the fix.

## Build it yourself

You need JDK 21 and Android SDK 36.

```sh
scripts/fetch-cores.sh            # downloads and checks the emulator cores
./gradlew :app:installDebug       # builds and installs on a connected device
```

Your build installs as **BitCaster Dev**, beside the released app. It keeps its own games and saves. To run it in an emulator on your computer, add `-Pemulator`.

The released app also includes PSP and PlayStation 2. To build those in, follow the [PSP](docs/cores.md#psp) and [PS2](docs/cores.md#playstation-2) setup instructions, then run `./gradlew -Ppsp -Pps2 :app:assembleDebug`. Add `-PlinkedPlay` for Linked Play on Android 13 or newer.

**Using a coding agent?** Point it at this repo. [AGENTS.md](AGENTS.md) tells it how to build, change and test BitCaster. Try: *"Fork BitCaster, get it running on my device and fix the button layout."*

## Help build it

- **Try it on your device** and [send a report](https://github.com/lockinflow-sudo/bitcaster/issues/new/choose).
- **Share an idea or your setup** in [Discussions](https://github.com/lockinflow-sudo/bitcaster/discussions).
- **Pick something to work on** from [Issues](https://github.com/lockinflow-sudo/bitcaster/issues).

What we'd like to tackle next:

- Better support for more devices, TVs and controllers
- [Smartwatches as controllers](docs/smartwatch.md)
- [More consoles](docs/adding-a-console.md)
- [An iPhone and iPad version](docs/apple.md), already in development

## More

- [Full guide to controls and settings](docs/playing.md)
- [Contributing and device support](CONTRIBUTING.md)
- [Where the emulator cores come from](docs/cores.md)

## License

BitCaster is licensed under [GPL-3.0](LICENSE). It uses [LibretroDroid](https://github.com/Swordfish90/LibretroDroid) and the FCEUmm, Gambatte, mGBA, Snes9x and PCSX ReARMed emulator cores, which have [their own licenses](docs/cores.md).

**The Snes9x core, which plays SNES games, is free for non-commercial use only**, under the [Snes9x license](app/src/main/assets/licenses/snes9x.txt). Don't sell BitCaster, or anything that includes it, with that core inside. To use BitCaster commercially, build it without Snes9x.

The app shows every license in **Settings → Help and about → Licenses**. BitCaster isn't affiliated with Nintendo or Sony.
