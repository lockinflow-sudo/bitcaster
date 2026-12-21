# Playing with BitCaster

How the controls and settings work. To install the app and add games, start with the [README](../README.md).

## TV performance

On the host, open **Pause → TV rendering**. Start with **1080p · Balanced**. If the picture stutters, try **720p · Performance** in the same part of the game. The choice applies immediately and carries over to future games. It limits the size of the picture BitCaster draws. Smart View and the TV still control the wireless stream and display settings.

For a two-player test, keep the second phone in **Use as controller** and leave Linked Play off. Compare how quickly each player's button presses appear on the TV. If both players feel delayed even with smooth motion, try the TV's Game Mode if available.

## Local multiplayer on NES, SNES and PlayStation

Put your controller in pairing mode and open **Pause → Multiplayer → Pair controller**. Allow **Nearby devices** if prompted. Choose your controller in Android’s device picker and confirm pairing if asked. Other Bluetooth devices may appear too. The game stays paused while you pair.

Android’s picker needs Location services turned on, but the standard build doesn’t request location or internet access. If the picker is unavailable, use the **Bluetooth settings** fallback. Controllers already paired with Android and USB gamepads work without granting Nearby devices access.

The host’s top bar shows connected players next to P1, including phones and physical gamepads. Tap any player number on the host to pause and open **Multiplayer**. The badges stay visible between turns. The game decides whose turn it is.

The phone always controls P1. The first gamepad shares P1 by default, so you can play solo without changing settings.

- **Phone and one gamepad** — Open **Pause → Multiplayer** before connecting for automatic P2 assignment. If already connected, tap **Use … as P2**.
- **Two gamepads** — Check the P1 and P2 rows. To switch players, tap a row and press a button on the controller you want there. If both controllers already have seats, they swap.
- **Three or four players** — Choose **Enable Four Score** for a compatible NES game. Assign the pads to P1–P4, or leave P1 to the phone and assign the others to P2–P4. Choose **Use two players** to turn the adapter off.

Resume and select the multiplayer mode inside the game. Some games check for the adapter at startup. Save your progress before restarting. Assignments last for the current game session, including when you move to a TV. Check the rows after reconnecting identical controllers.

SNES and PlayStation support two players. The controller phone switches to landscape and shows the matching face and shoulder buttons. Game Boy and Game Boy Color use one controller port. Link cable play isn’t supported.

## Use another Android phone as a controller

Install this build of BitCaster on both phones. Only the host needs the NES, SNES or PlayStation game. You can keep playing on the host screen or cast to a TV. The guest acts as a standard Bluetooth gamepad, so the phones don’t need to share a Wi-Fi network.

1. **Guest** — On an empty library, tap **Use as controller**. If you already have games, open the library gear → **Use as controller**. Tap **Start controller** and grant Nearby devices access.
2. **Host** — Open an NES, SNES or PlayStation game, then **Pause → Multiplayer → Add a phone**. Allow temporary Bluetooth visibility. On the guest tap **Find host phone** and select the host by its Bluetooth name. Confirm matching codes on both phones.
3. **Guest** — Confirm the host name and choose **Use controller**. Keep BitCaster in the foreground. No input goes to the host before this confirmation.
4. **Host** — Keep Multiplayer open while connecting. The guest takes P2 automatically. If already connected as P1, tap **Use … as P2**. Resume the game. For Robot Hop, press **A** on the guest to join. For a compatible four-player game, enable Four Score before assigning P3 or P4.

If the guest can’t find the host, reverse the search. Tap **Make visible** on the guest, then **Pair controller** on the host. Keep BitCaster open on both phones. Some Android versions turn visibility off as soon as the system prompt closes.

To reconnect, open **Pause → Multiplayer** on the host. On the guest, open **Use as controller**, tap **Reconnect to** followed by your host’s name, then confirm **Use controller**. BitCaster keeps the last three approved hosts locally and only offers shortcuts for devices still paired in Android. For other paired phones, choose **Start controller → Connect to paired device**.

The guest’s top-left badge shows the host’s current player number and color. A separate Bluetooth connection supplies the player number, controller layout and optional Linked Play invitation. If the host lacks Nearby devices access, names are ambiguous, or the connection is unavailable, the badge stays **PAD**. Check the host’s Multiplayer menu for the assignment.

Tap **•••** on the guest to disconnect. Switching apps or locking the guest phone can end the connection. The host keeps the game and saves.

Controller mode requires Android’s Bluetooth HID Device profile. Some phones don’t support it. Starting it can temporarily disconnect Bluetooth keyboards, mice and other gamepads attached to the guest. If a phone pairs but never appears as an input device, try reconnecting from the guest. A physical gamepad remains an alternative.

## Linked Play preview

For two Android 13 or newer phones, build BitCaster Dev with `./gradlew -PlinkedPlay :app:assembleDebug` and install the same build on both. Only the host needs the NES, SNES or PlayStation game. Bluetooth carries the controls and invitation. The game picture travels over local Wi-Fi. Sound stays on the host.

1. Connect both phones to the same private Wi-Fi network. Tap **P1** on the host and connect the other phone as **P2** using the steps above.
2. After P2 confirms **Use controller**, tap **Start Linked Play** beside the guest name on the host. The host resumes the game.
3. On P2, choose **Join Linked Play** within one minute, or **Controller only** to keep using Bluetooth alone.
4. To stop sharing, tap a player number on the host and choose **Stop Linked Play**. P2 can also tap **••• → Stop video**. After a brief Wi-Fi interruption, keep both apps open. Video retries automatically for about ten seconds while the Bluetooth player connection stays active. The picture may soften or update less often during busy scenes to reduce lag. If video stops completely, start a fresh invitation. After P2 stops video, the host may keep the session available for up to 12 seconds for reconnection. Tap **Stop Linked Play** on the host to end the session immediately.

If the button is missing, check that P2 shows a player number, both builds include Linked Play, and the phones have distinct Bluetooth names. Wi-Fi networks that isolate clients, VPN policies and different IPv4 subnets can prevent video. Bluetooth controls can still work. Switching displays or leaving the game can end sharing.

Only the opt-in debug build requests `INTERNET` and `ACCESS_NETWORK_STATE`. Android denies the internet permission to its default process, where the emulator runs. The video service and guest controller run in a second process in the same app, sharing its user ID and files. The host shares only its game surface. The guest receives the host certificate and a single-session token over paired Bluetooth, then connects over TLS. No game files are sent.

## Active Play

Turn on **Active Play** in **Settings → Motion**, from the home screen or the pause menu. **Active Play options** holds the jump and run settings. Hold the phone securely near your chest and wait a moment for the accelerometer to settle. The live preview shows detected actions without sending them to the game.

Open **Calibration wizard** on the Motion page while Active Play is on. Hold the phone steady in your playing position, then record two low and two high jumps. Walk, jog and run in place for six seconds each after the countdown. Keep the phone moving with you. The wizard checks for a steady pace and replays the samples through the movement detector to select step sensitivity. If the speeds overlap, go back and repeat the affected stage.

Try the live test, then choose **Save calibration** to apply your neutral position for this screen orientation, jump profile, measured paces, run threshold, momentum and step sensitivity. Canceling or leaving the app discards the draft. The profile is shared across games on this phone. Tilt must be enabled for steering, Motion uses the jump profile, and Automatic uses the run threshold. Walking and jogging both move without the run button in Automatic mode. The wizard keeps your existing modes and button mappings.

- Jump or make a quick upward lift followed by a stop to press A. **Jump hold** starts on Motion, which presses immediately on detected takeoff. BitCaster measures the push just before takeoff and uses sustained airtime to refine the button hold (100, 300 or 700 ms). Choose High or Short for a fixed hold. The preview labels the last button hold as low, medium or high. Actual jump height depends on the game.
- If jump heights feel reversed, tap **Calibrate jump height** in Motion mode. Hold the phone as you do in a game and follow the prompts for two low hops and two higher jumps, pausing at least one second between them. BitCaster remembers your two takeoff scores, even if the lower hop produces the stronger phone movement. If the scores overlap, the previous calibration stays in place. **Reset jump calibration** restores automatic detection.
- For NES Super Mario Bros., use A for jump and B for run. Build speed before jumping. Try High for consistent high jumps or Motion for hops and longer jumps. If A or B was assigned to both actions, the run button automatically moves to the other button.
- **Use platformer controls** sets jump to A, jump hold to Motion, run to B, step direction to Right and run mode to Automatic. It keeps sensitivity, threshold and momentum settings.
- **Automatic** uses three steady steps to measure running pace. At step sensitivity 6–10, two gentle steps or a quick pair of moderate steps can start walking without pressing the run button. Walk slowly or tilt to walk. Two consecutive fast step intervals engage B. The default threshold is 175 steps/min, with release below 167. Existing settings at the old 150 default switch to 175 once. You can still select 150. Use the live pace readout and adjust **Run threshold** to suit your stride.
- **Always run** adds the run button while moving, including steering with tilt or the touch D-pad. **Manual** leaves the run button to you. You can also hold the on-screen button to run at any pace in Automatic.
- **Step direction** applies while stepping with the phone level. Choose Manual to steer exclusively with tilt or touch. **Momentum** defaults to 500 ms. Slow strides get enough time for the next step. Jumping from rest leaves the D-pad neutral unless you steer. Walking or running in place before takeoff carries your pace into the jump. Keep stepping after landing to continue moving.
- Jump and run use separate buttons. Choosing a button already in use swaps the assignments. Raise sensitivity for missed actions or lower it for false triggers.

Active Play starts off. It uses the phone accelerometer and works alongside tilt on the phone and while casting. Settings apply across games. A finger on the D-pad takes priority over automatic movement.

## Tilt controls

Open the gear on the home screen or **Pause → Settings** during a game, then **Motion**. Turn on **Tilt controls**, open **Tilt options**, hold the phone at your usual angle, and tap **Set neutral position**. BitCaster remembers that angle separately for each screen rotation. Until you set it, the starting angle on each resume acts as neutral.

Lower an edge to move that way. The live preview shows the measured angles and the D-pad direction. Increase sensitivity for smaller movements or increase the dead zone if your hands drift. By default, each axis presses at 11° and releases at 5°. You can invert vertical movement or restrict tilt to left and right.

Touching the D-pad temporarily overrides tilt. A, B, Start and Select still work while tilting, including when playing on TV. Tilt starts off. Enhanced gyroscope tracking uses Android’s game rotation vector when available. The fallback uses the gravity sensor or accelerometer.

## Auto-rotate

Turn on **Auto-rotate** in **Settings**, from the home screen or the pause menu, to make BitCaster turn with your device even when Android's own auto-rotate is off. The screen turns once you close Settings. When it's off, BitCaster follows Android's setting. SNES and PlayStation games always play in landscape.

Held sideways, the game library hides Android's status and navigation bars, as games do. Swipe in from the edge to bring them back for a moment.

## Controller feedback

Open **Settings → Vibration** on the home screen or while paused. Enable **Rumble**, adjust the intensity (initially 65%), and tap **Test vibration**. On phones without amplitude control, the pulse timing changes with intensity. **Button feedback** controls the touch D-pad and game buttons independently and follows Android’s touch feedback settings.

- **Native game rumble** follows player one's rumble signals in supported games. Each sustained vibration is capped at five seconds per strength change.
- **Experimental impact detection** looks for a brief bright or red flash that returns to the previous scene. It samples only the game surface while playing, including on TV, and stores no recordings. It can react to unrelated flashes, miss damage, and use extra battery. It starts off. Native rumble takes priority.

## Game slot and shelf

- Swipe the controller carousel or tap a neighboring system to choose All systems, NES, Game Boy, SNES or PlayStation. Game Boy includes Game Boy Color. SNES and PlayStation games play in landscape, with four face buttons and shoulder keys. For a PlayStation game with a `.cue` file, select the `.cue` and all its `.bin` files together in **+ Add**. The library shows the game once, and deleting it removes its tracks. Search covers all systems, including the cartridge in the slot.
- **PRESS TO RESUME** shows the newest autosave for your selected system, or the most recent one overall in All systems. It appears only after a game has an autosave.
- **SHELFED** counts the remaining games, sorted alphabetically. Press a cartridge to start with its battery save. Use **⋮** to continue an older autosave or delete a game and its saves after confirmation.
- Use **+ Add** to import a game or ZIP containing multiple games. The original files stay on the phone.
