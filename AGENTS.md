# BitCaster

An Android app that plays the user's own NES, Game Boy, Game Boy Color, Game Boy Advance, SNES, PlayStation, PSP and PlayStation 2 games, on an Android phone or tablet, or cast to a TV with the device as the controller. Kotlin with plain Android views. LibretroDroid runs the emulator cores.

People fork this to make it work on their own devices. Help them do that without breaking anyone else's.

## Never

- **Uninstall BitCaster or clear its data.** That deletes the user's games and saves, and there's no backup. If an install fails over a signature mismatch, stop and tell the user.
- **Find, download, commit or link to commercial ROMs.** Ask the user for a game they have the right to use, or use [Robot Hop](demo/README.md), the test game in this repo.
- **Commit** signing keys, `keystore.properties`, `local.properties`, ROMs, saves or core files. The two Robot Hop files in `demo/` are the only exception.
- **Add a permission**, above all internet access, unless the user asked for something that needs it. Untrusted game files are parsed by native code, and having no network access limits the damage.
- **Push or open a pull request** unless the user asks.

## Adapt BitCaster to a device

1. Ask which device the user has and what feels wrong.
2. Try the app's own settings and calibration first. See [docs/playing.md](docs/playing.md).
3. Build, then make the smallest change that fixes it.
4. Run the tests, then try it on the device: [test-on-device](.agents/skills/test-on-device/SKILL.md).
5. Ask the user to check what you can't: feel, vibration, movement and a real TV.
6. Report what you tested on a real device, what you tested in an emulator and what you didn't test.

## Build and test

Needs JDK 21 and Android SDK 36.

```sh
scripts/fetch-cores.sh                              # once
./gradlew :app:assembleDebug                        # add -Pemulator for an x86_64 emulator
./gradlew :app:testDebugUnitTest :app:lintDebug     # before you finish
```

- Debug builds install as **BitCaster Dev** (`dev.bitcaster.app.dev`), beside the released app (`dev.bitcaster.app`).
- Release builds are shrunk. Test one if you touch `proguard-rules.pro`, reflection or LibretroDroid.
- After changing a dependency, run `./gradlew --write-verification-metadata sha256 :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug`. Check that the new entries in `gradle/verification-metadata.xml` are ones you expect. For a new Android Gradle Plugin, add the `aapt2` checksums for Mac and Windows too. Never turn verification off to get past an error.

## Where things are

Code is in `app/src/main/java/dev/projectx/arcade/`. The package keeps the project's old name. The app ID is separate.

| File | What it does |
| --- | --- |
| `MainActivity.kt`, `Library.kt` | Game library |
| `GameActivity.kt` | Playing, pausing, casting and controllers |
| `Session.kt`, `CoreGate.kt` | Emulator lifecycle and saves |
| `Games.kt`, `GameImport.kt`, `GameFiles.kt`, `DiscCheck.kt` | Importing, file types, save names and telling disc systems apart |
| `Storage.kt`, `StorageSheet.kt` | Space used, the space limit and saving a copy of a game |
| `ShareApp.kt` | Sending BitCaster itself to another phone |
| `PadLayout.kt`, `GamepadView.kt` | Button layout, drawing and touch |
| `Tilt.kt`, `TiltSensor.kt` | Tilt |
| `ActivePlay.kt`, `ActiveSensor.kt`, `JumpProfile.kt`, `PaceProfile.kt` | Jump and step detection |
| `Feedback.kt` | Vibration |
| `Tv.kt`, `LinkMonitor.kt` | TV display and the phone screen while casting |

## Easy to get wrong

- **Save names.** `Console` names and `saveKey()` are part of save filenames. Changing them orphans people's saves.
- **Emulator threads.** Core calls run on the GL thread and go through `CoreGate`, so the core can't be torn down while in use. Never block the main thread waiting for the GL thread while holding the gate.
- **File work** goes on `Games.io`, which keeps imports, saves and deletes in order.
- **Every layout.** Check portrait, landscape, both consoles, small screens and casting. `ArcadeTest` covers the sizes.
- **Every device.** Check for a feature or sensor, not a model name. If only one model needs a workaround, limit it to that model and say why.
- **Drawing.** `onDraw` runs up to 120 times a second. Don't create objects there if you can reuse them.

Keep changes small and match the code around them. If a pull request is wanted, follow [CONTRIBUTING.md](CONTRIBUTING.md).
