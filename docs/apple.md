# BitCaster on Apple devices

An iPhone and iPad version is in development in [`ios/`](../ios/README.md). It isn't available to download yet. You can build it yourself with Xcode, and there's a Mac version for testing.

It plays NES, Game Boy and Game Boy Color games, and has been tried on a real iPhone with [Robot Hop](../demo/README.md), including tilt and Active Play. The [iOS README](../ios/README.md) explains how to build it and lists what has been tested.

It's a separate app, because the Android screens and LibretroDroid, the library that runs the cores, don't work on Apple devices.

**Found a better way? Use it.** This page is a suggestion, not a set of rules. The firm parts only apply to a version you want merged here: the same cores, no commercial games and never losing a save. If you have a better idea for one of those, tell us in [Discussions](https://github.com/lockinflow-sudo/bitcaster/discussions) first.

## Use the same cores

To be merged here, the Apple version needs to use FCEUmm and Gambatte at the exact commits in [cores.md](cores.md), built from source. Don't download whatever build is newest.

- Games behave the same on every device, and saves have the best chance of moving between them.
- Everyone can see exactly which code is in the app.
- Updates happen on purpose: change the commit for Android and Apple together, then test both.

If a core needs a fix to build for Apple, keep the change small and include it in the repo. In your own fork, the choice is yours.

## Where to help

- **Try it on your iPhone or iPad** and tell us how it runs.
- **Test what hasn't been tested yet:** rumble, controllers, and AirPlay to a real TV.
- **Add a console.** Game Boy Advance, SNES and PlayStation play on Android but not on Apple devices yet.

Work in the `ios/` folder, without changing the Android app.

Using a coding agent? Try:

> Fork lockinflow-sudo/bitcaster and read AGENTS.md, docs/apple.md and ios/README.md. Build the iPhone app in `ios/`, get Robot Hop working on my iPhone, and report what you tested.

## Keep the same promises

- No commercial games included, and no links to any.
- No internet access unless a feature needs it.
- Limit the size of imports. `GameImport.kt` shows how.
- Never lose a save. `Session.kt` and `CoreGate.kt` show the cases that went wrong on Android.

## Sharing it

A shared version must follow the [GPL-3.0](../LICENSE) and the cores' own licenses, which includes sharing its source. GPL apps have run into trouble with App Store terms before, so look into that before planning a release there.

Tell us if you're working on this in [Discussions](https://github.com/lockinflow-sudo/bitcaster/discussions), so people can help.
