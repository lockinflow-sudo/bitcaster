# BitCaster for Apple Devices (iPhone, iPad & Mac)

Native Swift / SwiftUI / Metal port of BitCaster for iOS 16+ (iPhone & iPad) and macOS 14+, living completely under `ios/` without modifying the Android app.

It plays your own NES, Game Boy, and Game Boy Color ROMs using the exact same libretro cores (FCEUmm and Gambatte) and save-file layout (`v2/` save keys, atomic writes, `CoreGate` teardown protection) as Android.

---

## Architecture

| Module / Directory | Role |
| --- | --- |
| `BitCasterCore/Sources/CLibretro` | C libretro bridge (`bc_core_t`) supporting dynamic (`dlopen`) and static (`bc_core_symbols_t`) core loading, zero-alloc BGRA8888 pixel conversion (`RGB565`, `XRGB8888`, `0RGB1555`), stereo `int16_t` audio buffering, port-0 joypad state, rumble callbacks, save states, and SRAM. |
| `BitCasterCore/Sources/BitCasterCore` | Pure-Swift domain and session layer: `Console`, `GameFiles`, `GamesStore`, `GameImport` (pure-Swift ZIP Central Directory reader using Apple `Compression` with strict size/count limits), `Library`, `PadLayout`, `Tilt`, `ActivePlay` (`JumpProfile`, `PaceProfile`, `Impacts`), `Feedback`, `SettingsStore`, `CoreGate`, `LibretroCore`, and `EmulatorSession`. |
| `BitCasterCore/Sources/BitCasterAV` | Native Apple A/V and hardware runtime: `MetalVideoView` (inline MSL shader, nearest-neighbor retro pixels, `VideoFrameBuffer` + JPEG thumbnail capture), `AudioOutput` (`AVAudioEngine` + ring buffer handling 32768/44100/48000 Hz), `HardwareControllerManager` (`GCController` + keyboard mapper), `MotionSensorBridge` (`CoreMotion`), and `HapticEngine` (`CoreHaptics`). |
| `BitCasterCore/Sources/BitCasterUI` | Shared SwiftUI interface in BitCaster's Astra translucent hardware style: `LibraryView`, `CartridgeView`, `GamepadCanvasView` (exact `PadLayout.fit` geometry + iOS multi-touch `UIViewRepresentable` pad), `GamePlayView`, `AirPlayManager` (external display TV casting + iPhone controller mode), `SettingsView` (with Active Play calibration wizard), and `Theme`. |
| `BitCasterApp/` | Native iOS / iPadOS app target (`BitCasterApp.swift`, `Info.plist`, `Assets.xcassets`) packaged in `BitCaster.xcodeproj` and `project.yml`. |
| `BitCasterCore/Sources/BitCasterMac` | Runnable macOS companion app (`BitCasterMac`) for playing and testing locally with keyboard or Bluetooth/USB controller. |

---

## Emulator Cores

Per [`docs/cores.md`](../docs/cores.md) and [`docs/apple.md`](../docs/apple.md), compiled core binaries are never committed to the repo. `ios/scripts/build-cores.sh` fetches and builds the exact pinned upstream commits from source into gitignored build directories (`ios/.cores-build/`, `ios/Cores/`, `ios/Frameworks/`):

| Core | Console | Upstream Commit | License |
| --- | --- | --- | --- |
| **FCEUmm** | NES | [`libretro-fceumm@fb919fb6`](https://github.com/libretro/libretro-fceumm/tree/fb919fb6fa881aaa6279b765d480220579e5c606) | GPL-2.0 or later |
| **Gambatte** | Game Boy / Game Boy Color | [`gambatte-libretro@b14881d3`](https://github.com/libretro/gambatte-libretro/tree/b14881d382d251c75dcf465ccc9e0f1e1bb39ca9) | GPL-2.0 |

### Build cores for macOS (local app & test suite)

```sh
ios/scripts/build-cores.sh --macos
```

Outputs `ios/Cores/macos/libfceumm_libretro.dylib` and `ios/Cores/macos/libgambatte_libretro.dylib`.

### Build cores for iOS (iPhone, iPad & Simulator)

Requires full Xcode with the iOS SDK installed:

```sh
ios/scripts/build-cores.sh --ios
```

Outputs `ios/Frameworks/FCEUmmCore.xcframework` and `ios/Frameworks/GambatteCore.xcframework` (each containing `iphoneos` arm64 and `iphonesimulator` arm64/x86_64 slices).

---

## Running on iPhone / iPad (Xcode)

1. Build the iOS core XCFrameworks:
   ```sh
   ios/scripts/build-cores.sh --ios
   ```
2. Open `ios/BitCaster.xcodeproj` in Xcode 15 or newer.
   - A checked-in `BitCaster.xcodeproj` is provided so you do not need XcodeGen. If you edit `ios/project.yml`, you can regenerate the project with `xcodegen generate` from `ios/`.
3. Under **BitCaster target → Signing & Capabilities**, select your Apple Developer Team (and adjust the bundle identifier if deploying with a personal Apple ID).
4. Select your connected iPhone/iPad (or Simulator) and press **Run** (`⌘R`).
   - The **Embed Libretro Core Frameworks** build phase automatically selects the device or simulator slice from `ios/Frameworks/*.xcframework`, embeds `FCEUmmCore.framework` and `GambatteCore.framework` into `BitCaster.app/Frameworks/`, and signs them.
5. Add a game by tapping **+ Add** (or opening `.nes`, `.gb`, `.gbc`, or `.zip` files from the Files app / Finder File Sharing). Try [`demo/Robot Hop.nes`](../demo/Robot%20Hop.nes) or [`demo/Robot Hop.gbc`](../demo/Robot%20Hop.gbc) first.

---

## Running & Testing on macOS

### Build and run the macOS companion app

```sh
ios/scripts/build-cores.sh --macos
cd ios/BitCasterCore
swift run BitCasterMac
```

Keyboard controls on Mac (and iPad hardware keyboards):
- **D-Pad:** Arrow keys or `WASD`
- **B:** `Z` or `K`
- **A:** `X` or `J`
- **Select:** `Shift` or `Tab`
- **Start:** `Return`
- **Menu:** `Escape`

### Run the automated test suite

```sh
ios/scripts/build-cores.sh --macos
cd ios/BitCasterCore
swift test
```

> **Note for macOS Command Line Tools without full Xcode:** Standalone CLT ships Swift Testing (`Testing.framework`) without `XCTest.framework` and places `libTestingMacros.dylib` under `host/plugins/testing`. Run:
> ```sh
> swift test --disable-xctest -Xswiftc -plugin-path -Xswiftc /Library/Developer/CommandLineTools/usr/lib/swift/host/plugins/testing
> ```

The test suite (`BitCasterCoreTests`) covers all ported Android unit tests (`ArcadeLayoutTests`, `GameImportTests`, `LibraryTests`, `TiltTests`, `ActivePlayTests`, `FeedbackTests`, `CoreGateTests`) plus `RealCoreIntegrationTests`, which imports `demo/Robot Hop.nes` and `demo/Robot Hop.gbc` (directly and via real DEFLATE `.zip` archives), boots the compiled FCEUmm and Gambatte cores, verifies BGRA8 video output (`256×240` NES, `160×144` GBC) and stereo audio output, sends `JoypadButtons` inputs to confirm framebuffer response, and verifies `quick`/`auto`/`backgroundSave` state persistence + fresh-session resume.

---

## Licensing & Privacy Promises

- **Licenses:** BitCaster is licensed under [GPL-3.0](../LICENSE). FCEUmm is GPL-2.0+ and Gambatte is GPL-2.0. Any distribution must comply with GPL-3.0 and the cores' licenses, including providing corresponding source. As noted in [`docs/apple.md`](../docs/apple.md), review Apple App Store terms vs. GPL-3.0 before planning an App Store release.
- **No commercial ROMs:** BitCaster ships no commercial games and links to none. Only the repo's own GPL-3.0 homebrew demo (`demo/Robot Hop.nes` / `demo/Robot Hop.gbc`) is used for testing.
- **No network permissions:** `Info.plist` adds no network/ATS exceptions or unnecessary privacy permissions.
- **Import safety & save durability:** `GameImport` enforces the same 32 MiB/game, 128 MiB/archive, 256 MiB/unpacked, and 1,000-game limits as Android and only inflates playable entries. Saves use atomic temp-file writes (`replaceBytes`) serialized on `GamesStore.sharedIOQueue` and guarded by `CoreGate`.

---

## Verification Status

### Verified on Physical iPhone, iOS Simulator & macOS
- **Physical iPhone (`arm64` Release build):** Signed and deployed on device; verified Robot Hop (NES & GBC) playback, multi-touch controls, Files picker ROM filtering, multi-screen detection fix, Play on TV flow, and live CoreMotion **Tilt** + **Active Play** (move + jump, including unfolded foldable IMU offset handling).
- **macOS & iOS Simulator (Xcode 27.3, iPhone 18 Pro · iOS 27.3):**
  - `ios/scripts/build-cores.sh --macos` and `--ios`: compiled unmodified pinned commits of FCEUmm (`fb919fb6`) and Gambatte (`b14881d3`) for macOS (arm64) and iOS (`iphoneos` arm64 + `iphonesimulator` arm64/x86_64 XCFrameworks).
  - `xcodebuild build` on `ios/BitCaster.xcodeproj` (`iphoneos` Release & `iphonesimulator` Debug): built cleanly with both `FCEUmmCore.framework` and `GambatteCore.framework` embedded and signed.
  - `xcodebuild test` (`BitCasterCore-Package` on iPhone 18 Pro Simulator) and `swift test` (macOS): **68 tests in 8 suites passed, 0 failures, 0 skips**, including real FCEUmm & Gambatte E2E tests against `Robot Hop.nes` and `Robot Hop.gbc`.
  - Live Simulator walkthrough on iPhone 18 Pro (iOS 27.3): imported `Robot Hop.nes` & `Robot Hop.gbc` via the iOS Files picker, played both with on-screen controls, saved state, closed and cold-relaunched the app, and resumed mid-game with live cartridge thumbnail art.

### Not Yet Tested on Physical Hardware
- CoreHaptics rumble feel, Bluetooth/USB controller hardware, and live AirPlay Screen Mirroring on a physical TV.
