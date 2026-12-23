# PSP support for BitCaster

## What works in the opt-in build

Use **+ Add** to select a PSP game ISO or CSO directly. The PSP edition converts ISO images to CSO v1 in the app's private storage. It reads back each sector and compares a SHA-256 digest with the original before publishing the file. You can cancel during compression or verification. Your original stays in place. Keep it as your backup.

The importer accepts sector-aligned images up to 2 GiB with the PSP GAME system identifier. It uses the provider's size, falling back to the ISO volume size. A padded image needs a provider that reports its full length. A precompressed CSO is checked and copied without recompression. A duplicate CSO name is rejected to avoid replacing an existing game or attaching its saves to a different image. PSP images inside ZIP archives are skipped. PBP and CHD remain PlayStation formats.

The library stores `Example.iso` as `Example.cso` and uses `PSP-Example.cso` for BitCaster's state slots. The emulated memory stick lives in the shared PSP save directory. Deleting a game leaves that stick intact. There is no timed PSP state capture during play. Use pause, manual save, backgrounding and exit for checkpoints.

### Building

Use the normal JDK 21 and Android SDK 36 setup with NDK 29.0.14206865, CMake, Make, Python 3 and Git. Set `ANDROID_HOME`. The native build downloads pinned source and submodules on the build machine. The app needs no network access.

```sh
scripts/fetch-cores.sh
scripts/build-psp.sh
./gradlew -Ppsp :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :app:lintDebug
```

Set `JOBS=2` to reduce build concurrency. The patches are in [scripts/psp](../scripts/psp/). Generated libraries, assets and build trees stay under the ignored `.tmp/` folder. Standard builds omit those files and hide PSP. This build supports arm64 with GLES 3 only. Omit `-Pemulator` and `-Parm32`.

We use PPSSPP's ARM64 JIT and GLES renderer at 480×272. The build removes Vulkan as a backend, post-shader translation and UPnP, restricts exports to the libretro interface, discards unused sections, folds identical code where safe and compiles FFmpeg for size. The pack includes the replacement fonts, PPGe atlas, compatibility and language metadata, English strings and shaders. The frontend patch replaces the leaked native state buffer with an owned vector and checks serialization success. Only the PSP edition uses the patched frontend.

### Results on 2026-12-21

| Measurement | Result |
| --- | ---: |
| Stock arm64 PPSSPP | 20.04 MiB |
| BitCaster arm64 PPSSPP | 11.42 MiB |
| Compressed assets | 5.60 MiB |
| Standard unsigned release APK | 12.52 MiB |
| PSP unsigned release APK | 29.50 MiB |
| Added release size, calculated before rounding | 16.99 MiB |

The 43% core size reduction is measured against the same revision. This does not establish a frame-rate improvement. Both builds passed unit tests and lint. The APK permissions matched.

On a Galaxy S24 Ultra running Android 17, an original homebrew input probe imported from ISO, launched from CSO on GLES 3.2, responded to the analog stick and cross button, and exercised manual save/load, exit and resume. A shrunk Dev build resumed it too. Across 12 pause/resume cycles, the debug build reported 40 MiB states and native heap PSS stayed near 50 MiB. The probe's on-device CSO and a separate 128 MiB synthetic test passed independent maxcso decompression and byte comparisons. The reader also accepted a maxcso-generated CSO.

Still untested are sustained gameplay speed, complex games, audio quality, native memory-stick saves, international dialogs, physical controllers, casting and other devices. Review the source distribution and asset notices before publishing.

## Original research and proposed follow-up tests

The sections below describe the initial assessment and design options before the implementation above.

**Recommendation — offer PPSSPP in an opt-in arm64 build.** Keep the standard APK offline and the same size. Target native 480×272 at full emulation speed, with one player and ISO/CSO import. Budget **30 MiB extra per ABI** for the PSP APK including shared assets. Fix the frontend's state handling before enabling PSP autosave or display switching.

The estimates below use the unmodified nightly core and several candidate asset sets.

## Core and delivery

[PPSSPP](https://github.com/hrydgard/ppsspp/tree/161d8cfd7f0f7b5327a786b1db1f9cd28ab36866) has an Android libretro build, hardware rendering, a dynamic recompiler and a working integration precedent in Lemuroid. I found no smaller drop-in Android core with comparable support. Standalone PPSSPP is useful as a performance reference but launching it externally would give up BitCaster's control of the view, inputs, saves and TV handoff.

I downloaded `ppsspp_libretro_android.so.zip` from each ABI under the [libretro nightly directory](https://buildbot.libretro.com/nightly/android/latest/). All three libraries contain revision `161d8cf`. To repeat, count archive bytes, unzip and count ELF bytes, then check the revision with `strings` and segment alignment with `readelf -lW`. Latest moves. Pin verified artifacts before distribution.

| ABI | Library bytes | Stored MiB | ZIP bytes | Deflated MiB |
| --- | ---: | ---: | ---: | ---: |
| arm64-v8a | 21,017,960 | 20.04 | 8,441,124 | 8.05 |
| x86_64 | 22,638,312 | 21.59 | 8,894,871 | 8.48 |
| armeabi-v7a | 15,606,244 | 14.88 | 7,872,638 | 7.51 |

The ZIP estimates a compressed library's contribution, including a small archive header. **BitCaster actually stores native libraries uncompressed** (`app/build.gradle`, `useLegacyPackaging = false`). Expect about 20 MiB for arm64 alone before assets, signing and alignment. The emulator flag adds x86_64 alongside arm64, about 41.6 MiB combined before assets. Keep direct loading and check the final APK's entries, hashes and 16 KiB alignment. Both 64-bit samples show 0x4000 LOAD alignment. Don't change packaging for every console to save download bytes.

### Assets and licensing

The [libretro entry point](https://github.com/hrydgard/ppsspp/blob/161d8cf/libretro/libretro.cpp) mounts `<systemDirectory>/PPSSPP/` and warns if `compat.ini` is missing. No Sony BIOS is needed. Use the matching [assets tree](https://github.com/hrydgard/ppsspp/tree/161d8cf/assets) and [Libretro setup guide](https://docs.libretro.com/library/ppsspp/). Keep the directory structure directly under `Games.system(context)/PPSSPP`, without an extra `assets/` level.

| Candidate pack | Extracted MiB | ZIP MiB |
| --- | ---: | ---: |
| All tracked asset files excluding uninitialized debugger submodule | 16.36 | 9.74 |
| Recommended first cut | 13.15 | 8.20 |
| Smaller experimental cut | 7.25 | 5.58 |

Measured with Python ZIP_DEFLATED at default compression, paths relative to `assets/`. The smaller cut includes all `flash0/`, `ppge_atlas.meta`, `ppge_atlas.zim`, `compat.ini`, `langregion.ini` and `shaders/`. The first cut also includes `lang/`, `font_atlas.*` and `asciifont_atlas.*`. Start with the full tree as a control. Compare both cuts against it before shipping.

- Keep every [replacement font](https://github.com/hrydgard/ppsspp/blob/161d8cf/Core/HLE/sceFont.cpp) in `flash0/font/` including Japanese and Korean. Fonts alone cost 4.77 MiB compressed. Losing glyphs can make games unusable. [PPGe](https://github.com/hrydgard/ppsspp/blob/161d8cf/Core/Util/PPGeDraw.cpp) uses the atlas for PSP dialogs. Check save/load, keyboard, accents and CJK text.
- The postprocessing shaders cost only 0.10 MiB compressed. Keep them initially, with effects off. Standalone UI art, sounds, desktop fonts, controller database and lookup data are better candidates to omit. Check missing-file logs and game behavior. Neither subset is a proven minimum.
- A precompressed first-cut pack plus arm64 is about **28.25 MiB** in the APK or **16.25 MiB** if both components are compressed. Allow another 13.15 MiB installed for extraction, temporary space during upgrades, then games and saves. Extract once on `Games.io` before creating the view. Verify a versioned manifest and stage replacements with rollback. Never replace the memory stick during an asset update.
- PPSSPP's [README](https://github.com/hrydgard/ppsspp/blob/161d8cf/README.md) specifies GPL-2.0-or-later. Record exact source, build instructions, corresponding source availability and bundled third-party and font notices in `docs/cores.md`, `Licenses.kt` and `app/src/main/assets/licenses/`. Check redistribution terms for the actual pack separately. Use upstream replacements only.

[Lemuroid's build](https://github.com/Swordfish90/Lemuroid/blob/3625bc1/lemuroid-app/build.gradle.kts) has bundled and dynamic variants, a PPSSPP feature and a warning about stripping cores. Its [asset manager](https://github.com/Swordfish90/Lemuroid/blob/3625bc1/retrograde-app-shared/src/main/java/com/swordfish/lemuroid/lib/core/assetsmanager/PPSSPPAssetsManager.kt) separately downloads a versioned 1.15 ZIP. Its [system configuration](https://github.com/Swordfish90/Lemuroid/blob/3625bc1/retrograde-app-shared/src/main/java/com/swordfish/lemuroid/lib/library/GameSystem.kt) enables frame duplication and offers tuning. Follow its separation of core and assets with a matching local pack.

For sideloading, publish a complete optional APK with the same application ID and signing identity and a compatible version code. Users can install it over the standard edition without clearing data. Keep PSP files safe and hide unsupported launches when switching back. For future Play distribution, [on-demand feature delivery](https://developer.android.com/guide/playcore/feature-delivery/on-demand) could deliver both together through Play. Verify split native loading, offline restart and the merged manifest first. This adds bundle and installer work and doesn't serve ordinary APK installs. Avoid in-app network downloads and arbitrary user-selected native libraries. No permission changes.

## Rendering, saves and TV

**The GPU interface exists in 0.14.0.** [GLRetroView](https://github.com/Swordfish90/LibretroDroid/blob/0.14.0/libretrodroid/src/main/java/com/swordfish/libretrodroid/GLRetroView.kt) selects EGL ES 3 on capable devices, otherwise ES 2, and requests context preservation on pause. The [frontend environment](https://github.com/Swordfish90/LibretroDroid/blob/0.14.0/libretrodroid/src/main/cpp/environment.cpp) advertises GLES3, accepts hardware rendering and supplies the framebuffer, EGL function lookup and context callbacks. [PPSSPP selects GL](https://github.com/hrydgard/ppsspp/blob/161d8cf/libretro/LibretroGraphicsContext.cpp) for that preference. Its [Android build](https://github.com/hrydgard/ppsspp/blob/161d8cf/libretro/jni/Android.mk) defines USING_GLES2 and DYNAREC, and its [GL wrapper](https://github.com/hrydgard/ppsspp/blob/161d8cf/libretro/LibretroGLContext.h) requests the ES 2 callback type and runs a separate emulation thread. Require ES 3 for the initial PSP path only. Verify actual driver, framebuffer orientation, colors, sound and context recreation.

### Release blocker in the current frontend

[LibretroDroid 0.14.0](https://github.com/Swordfish90/LibretroDroid/blob/0.14.0/libretrodroid/src/main/cpp/libretrodroid.cpp#L573) allocates a native array and ignores the return from `retro_serialize`. [JNI](https://github.com/Swordfish90/LibretroDroid/blob/0.14.0/libretrodroid/src/main/cpp/libretrodroidjni.cpp#L194) copies it to Java without freeing it. I also checked the successful return path in the pinned arm64 AAR. This affects existing cores too. A nonempty array can represent a failed save, and repeated captures leak native memory. PPSSPP reports 128 MiB before GPU readiness, when serialization fails, and sizes later buffers in 8 MiB steps. Actual gameplay state sizes need measurement.

1. Backport [upstream's owned vector and success check](https://github.com/Swordfish90/LibretroDroid/blob/45e716f/libretrodroid/src/main/cpp/libretrodroid.cpp) plus the matching [JNI change](https://github.com/Swordfish90/LibretroDroid/blob/45e716f/libretrodroid/src/main/cpp/libretrodroidjni.cpp) to a pinned build, or verify a release containing them. Handle allocation failure and return no snapshot on failure. Test failed writes preserve the prior good slot. Check native and Java memory across 100 captures before committing to the dependency.
2. Preserve `GameActivity.kt`'s first `FrameRendered` wait, also used by [Lemuroid](https://github.com/Swordfish90/Lemuroid/blob/3625bc1/lemuroid-app/src/main/java/com/swordfish/lemuroid/app/shared/game/viewmodel/GameViewModelSaves.kt). Confirm GPU readiness before capture. Keep `Session.kt` calls on the GL queue inside `CoreGate`, with direct `false` serialization flags. Pause before closing the gate. Never wait for GL on the main thread while holding it. Test paused GL events with a lost context.
3. Measure `BitCasterPerf` capture bytes and p50/p95 time, peak memory and file latency. The 500 ms coroutine timeout cannot interrupt native work. Restore currently captures again in the same call. Defer that capture for PSP and avoid overlapping or queued snapshots. Begin with explicit saves, pause/background and handoff. Add periodic recovery only if measured stalls are acceptable. A longer interval alone won't fix a hitch. Keep a last good checkpoint and report its age on recovery.
4. Normal in-game saves use [memory-stick files](https://github.com/hrydgard/ppsspp/blob/161d8cf/Core/Util/PathUtil.cpp), typically `Games.saves(context)/PSP/SAVEDATA/<game ID…>`. PPSSPP exposes no save RAM. Skip the SRAM path for PSP. Preserve the shared stick on game deletion. Verify a cold boot with states disabled. Keep quick, auto, art and handoff under existing `v2/PSP-<filename>` rules. Track state compatibility across core upgrades and offer a clean boot without discarding saves.
5. `Tv.kt` presents the one GL view on the external display. The phone shows `LinkMonitor` and controls. `switchDisplay()` saves a handoff, recreates the activity and restores into a new context. Require a fresh successful snapshot for voluntary switches. Today `allowFallback = true` can silently rewind. Reserve fallback for unexpected loss, warn about rollback and keep failed handoffs recoverable without an endless restore loop. Check unplug during save, repeated reconnects, background/resume, audio latency and the 480:272 aspect on both screens.

### Initial options

Pass [core variables](https://github.com/hrydgard/ppsspp/blob/161d8cf/libretro/libretro_core_options.h) before loading. Keys below omit `ppsspp_`. Log effective values in debug builds.

| Keys | First trial | Reason |
| --- | --- | --- |
| backend, software_rendering | opengl, disabled | Use the GLES path. Avoid Vulkan negotiation. |
| cpu_core | JIT | Verify Android dynarec. Try `IR JIT` (IR interpreter) if unavailable or unstable. |
| internal_resolution, texture_scaling_level | 480x272, disabled | Establish speed and thermal headroom before optional 960x544. |
| frameskip, auto_frameskip, frame_duplication | disabled, disabled, enabled | Check 30 and 60 fps pacing. Test bounded skip 1 only for struggling games. |
| fast_memory | disabled initially | Upstream marks its enabled default unstable. Compare speed and crashes with both. |
| io_timing_method | Fast | Try Host or Simulate UMD delays for loading or timing faults. |

## Implementation order

1. **Prove the runtime first.** Address the frontend blocker above. Add an opt-in `-Ppsp` source directory for JNI and assets in `app/build.gradle`, outside always-packaged `src/main`. Extend `scripts/fetch-cores.sh` with separate pinned checksums for the optional files, renaming to `libppsspp_libretro_android.so`. Don't commit binaries. Compare packaged bytes to inputs and exempt just PPSSPP from stripping if necessary. Smoke-test a permitted PSP homebrew image, first frame, native save, state round trip and teardown before building UI. Robot Hop cannot exercise PSP.
2. **Register and import.** Merge the concurrent GBA changes first. Append `PSP` in `GameFiles.kt` with `480f / 272f`, diamond landscape controls and `disc = true`. Preserve every existing enum name and `saveKey()`, including the long-name hash. Update exhaustive branches, filter availability in `SystemCarousel.kt`, `Library.kt`, `MainActivity.kt`, import and launch. Add a handheld icon and disc shelf treatment. Keep games visible to storage management even when the feature is absent.
3. **Start with ISO and CSO.** The measured core advertises `elf|iso|cso|prx|pbp|chd` and needs a full path. Validate PSP content before launch, since ISO alone is ambiguous. Defer ELF/PRX and multi-file homebrew. PBP and CHD already belong to PlayStation. `Console.forFile` takes the first match, including on rescans and save lookup. Later use a persistent PSP-specific location or explicit metadata with a legacy PS1 default and tests across restart, rename and delete. Never reclassify existing files by extension alone.
4. **Bound storage and latency.** `Games.kt` opens a picker stream. `GameImport.kt` copies once in 64 KiB chunks into private staging, then renames on the same filesystem. A local original remains, so a 1.7 GiB image needs another 1.7 GiB plus saves and headroom. At 40 MiB/s that copy alone takes about 44 seconds. Prefer direct CSO for space, benchmark decompression against ISO. Set a PSP-only 2 GiB Long limit, leaving the 1 GiB PS1, 32 MiB cartridge and 128/256 MiB archive/expanded caps unchanged. Prefer direct files over ZIP. Preflight known sizes and free space, enforce streamed limits for unknown lengths, report oversize explicitly, support progress/cancel and avoid overwriting same-name games. Keep ordered `Games.io` work and prevent a long import from delaying a live session's saves.
5. **Wire the session and TV** as above in `GameActivity.kt` and `Session.kt`. Keep single-player port 0. Reuse the existing Presentation and casting audio configuration. Test cold launch on TV independently of mid-game switching.
6. **Add one independent analog stick.** In `PadLayout.kt` reuse the PlayStation diamond (△ ○ ✕ □) and SNES shoulder count (L/R), Start and Select. Reserve a separate left thumb area below the D-pad in landscape and cast layouts. In `GamepadView.kt` track a separate pointer ID, clamp to a unit circle, apply a radial dead zone and reuse drawing objects. Center on release, cancel, pause, disconnect or reassignment. Keep digital and analog input simultaneous.
7. **Preserve physical mapping.** `Controllers.kt` already swaps Android A/B and X/Y for explicit ports. Android A/B/X/Y → RetroPad B/A/Y/X → PSP cross/circle/square/triangle. L1/R1 → L/R. Keep Start/Select and D-pad keys. For PSP split hat axes from continuous AXIS_X/Y in `GameActivity.dispatchGenericMotionEvent`. The current `direction()` quantizes sticks into D-pad presses. Route touch and physical analog through `PlayerInputs.kt` to [MOTION_SOURCE_ANALOG_LEFT](https://github.com/Swordfish90/LibretroDroid/blob/0.14.0/libretrodroid/src/main/cpp/input.cpp) with normalized floats and device flat handling. Test source changes and diagonals. Leave other consoles and linked controller protocols unchanged.
8. **Verify before release.** Extend `GameImportTest`, `LibraryTest`, `ArcadeTest`, `PlayerInputsTest` and `CoreGateTest` for caps and cleanup, PS1/GBA save stability, missing packs, small landscape/cast hit boxes, analog reset and teardown. Run unit tests and lint. For the dependency change run the repository's SHA-256 verification workflow, review metadata and test shrunk release plus debug builds with and without PSP. Compare APK sizes and permissions. Reject any added permission, corrupt restore, native memory growth per capture or regression on existing consoles.

## Device decision

- **S24 Ultra** — first target. [Snapdragon 8 Gen 3 for Galaxy](https://www.qualcomm.com/news/releases/2024/01/qualcomm-and-samsung-bring-the-most-advanced-snapdragon-ever-to-) makes 1× realistic and 2× worth measuring.
- **OnePlus** — model unknown. Try 1× on arm64 with GLES3. Record SoC, GPU driver, RAM and sustained results before promising higher resolution.
- **32-bit Fire tablet** — omit PSP initially. A v7a core exists, but the custom `-Parm32` build also needs matching libraries, and memory pressure, driver support and sustained speed are unknown. Lightweight titles may work. Keep the existing consoles usable.
- **x86_64 Android emulator** — useful for packaging, import and lifecycle checks. Measure speed on physical hardware.

Use capabilities, never model checks. Run a light and demanding authorized title for 20 minutes each, phone and real TV. Record emulation speed versus nominal rate, frame-time spikes, audio underruns, heat, memory and save latency. Target sustained full speed at 1× with no recurring audio gaps. Repeat at least ten pause/resume and display cycles, force an unexpected disconnect and verify progress after process restart. Ship PSP only on configurations that pass.
