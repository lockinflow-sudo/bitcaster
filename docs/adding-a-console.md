# Adding a console

Each new system gets a controller or handheld icon in the existing carousel. The selected system stays centered with one neighbor on either side, so the shelf keeps the same amount of space as the library grows. Search still covers every system.

The [interactive carousel prototype](../design/system-carousel.html) shows two possible additions. The current Android build supports NES, Game Boy / Color, SNES, PlayStation and Game Boy Advance.

| System | Carousel icon | Shelf and resume slot | Phone controls |
| --- | --- | --- | --- |
| SNES | Rounded gamepad | A wide cartridge with a green label presses down into its socket | Four face buttons in a diamond, plus L and R |
| PlayStation | Twin-grip gamepad | A curved disc edge slides into a thin drive opening | Four face buttons and shoulder controls |
| Game Boy Advance | Sideways handheld | A handheld cartridge, like Game Boy | A and B on a slope, plus L and R, in either orientation |

The shelf and **PRESS TO RESUME** use the same top-down view and loading motion for each system. Switching systems brings up that system’s latest autosave. **All systems** keeps the most recent autosave across the library. **SHELFED** counts only the games below the slot.

To add a system to Android, bundle and test its emulator core, then register its file formats and screen aspect ratio in [Console](../app/src/main/java/dev/projectx/arcade/GameFiles.kt). Keep existing console IDs stable because save filenames use them. Add the carousel icon, media shape, label and insertion motion, then map the controller buttons for phone and TV play. `PadStyle` in [PadLayout](../app/src/main/java/dev/projectx/arcade/PadLayout.kt) chooses two face buttons, two with L and R, or four in a diamond with shoulder keys. Add a new `PadStyle` at the end: Linked Play sends its position to the guest phone. Four-button systems play in landscape only. Before release, test import, search, launch, save and resume alongside existing systems.
