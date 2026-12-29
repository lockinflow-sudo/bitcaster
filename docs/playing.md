# Playing with BitCaster

How the controls and settings work. To install the app and add games, start with the [README](../README.md).

## Android Auto preview

Use a phone running Android 15 or later and a compatible Android Auto head unit while parked. The game and saves stay on the phone.

1. Add games to BitCaster on the phone. If you want a physical gamepad, pair it with the phone.
   Android Auto hides apps that didn’t come from Google Play. The first time, open Android Auto’s settings on the phone, tap **Version** until it offers developer settings, then choose **⋮ → Developer settings → Unknown sources**.
2. Open BitCaster from the Android Auto launcher. The dashboard shows a controller, your phone's name and **Choose a game on your phone**.
3. Open BitCaster on the same phone and start or resume a game. The dashboard shows the game. The phone shows the touch controller. Keep BitCaster open on the phone for gamepad input.
4. Use the phone's menu key, or swipe back, to pause. The menu opens on the phone and the dashboard shows **Paused**. If you leave BitCaster on the phone while the menu is open, it moves to the dashboard. Exit the game before disconnecting.

On a gamepad, press **Select** and **Start** together (**−** and **+** on some) to open the menu on the dashboard instead. A Guide or PS button may work too, but Android often keeps Home for itself. Move with the d-pad or left stick. The menu says which buttons choose and go back. Tap **Open menu here** on the phone for the full menu.

With a gamepad connected and BitCaster open on the phone, you can also pick games on the dashboard. Press **A** (✕ on PlayStation) or **Start** on the start screen, or choose **Change game** in the gamepad's menu. Games are listed by when you last played them, and continue where you left off. Left and right, or **L1** and **R1**, turn the same carousel of systems as in the library, with only the systems you have games for. Changing games saves the current one first. Controllers don't tell Android whether **A** is the bottom or right button, so BitCaster learns it from the button you press here.

If you leave BitCaster on the phone or its screen turns off during a game, the game pauses and saves. Open BitCaster on the phone again, or choose **Resume** or **Exit to games** on the dashboard.

Games play through the car speakers. Wireless Android Auto can delay car sound by about half a second. A USB connection avoids this. On builds with [Android Auto audio support](cores.md#android-auto-audio), you can also choose another sound output in **Pause → Game options**. BitCaster remembers the choice for that game. To change what other games use, open **Settings → Android Auto**:

- **Car speakers** is the default.
- **Car speakers · Voice channel (test)** sends the sound the way navigation prompts go. It may arrive sooner on some receivers, but can sound worse or lower other audio.
- **Phone or wired headphones** plays the sound from the phone, without Android Auto's delay.

**Low latency audio**, on the same page, shortens the emulator's audio queue for wired and wireless Android Auto. If sound crackles, drops out or plays through the wrong speaker, turn it off. It applies to the next game you start. Phone and TV play keep their usual settings.

The dashboard picture fills the screen by default, which stretches most games. Use **Pause → Game options → Picture** to choose Original or Zoom. The dashboard changes as you tap, so you can compare them. BitCaster remembers this for each console, separately from the TV setting.

## TV performance

On the host, start casting, then open **Pause → Game options**. Start with **TV quality** at **1080p**. If the picture stutters, try **720p** in the same part of the game. The choice applies when you resume and carries over to future games. It limits the size of the picture BitCaster draws. Smart View and the TV still control the wireless stream and display settings.

**TV picture** remembers a setting for each console. Original keeps the whole picture in proportion. Full screen stretches it to fit the TV. Zoom crops the edges and can hide scores or menus. Games that draw their own borders may still show them.

For NES, Game Boy, SNES and PlayStation, turn on **Smoothing** to soften pixel edges. For PSP, try **PSP resolution → 2×** for sharper 3D graphics. Try 3× or 4× if play stays smooth. Return to 1× if the phone gets hot or the game slows down. Changing PSP resolution while casting saves and reloads the game. These choices only affect TV play.

For a two-player test, choose **Gamepad only** on the second phone. Compare how quickly each player's button presses appear on the TV. If both players feel delayed even with smooth motion, try the TV's Game Mode if available.

## Controllers and multiplayer

Open **Pause → Controllers**, or tap the player number in the top bar (except on Game Boy and Game Boy Advance). Each player is a seat, with an icon and the name of what controls it. NES, SNES and PlayStation have two seats, or four on NES with the Four Score. Game Boy, Game Boy Color and Game Boy Advance have one.

The phone plays as P1 until a controller takes that seat. The phone’s touch, tilt and Active Play controls then turn off and dim, but its menu still works. They come back when the controller turns off. To use both at once, tap P1’s seat and turn on **Use the touchscreen too**. A gamepad that connects outside this menu takes the first open seat, starting with P1. A phone used as a controller takes the first open seat from P2.

- **Pair a controller** — Put it in pairing mode, tap the seat you want, then **Pair a new controller**. Allow **Nearby devices** if prompted, and choose it in Android’s picker. It takes the seat you tapped. The picker lists likely controllers only. If yours is missing, choose **Show all Bluetooth devices**.
- **Saved controllers** — Controllers you’ve used are listed when you tap a seat. Choose one, then turn it on, and it takes that seat. The list stays on your device.
- **See, test or forget controllers** — **Settings → Controllers** shows which controllers are connected and pairs new ones. Tap a connected gamepad to light up its buttons as you press them, or any saved controller to forget it. BitCaster can’t connect a gamepad itself. Turn the gamepad on and it reconnects. In a game, tap a seat, then **Test buttons**, or **Change controller → Test or forget controllers**.
- **See who’s connected** — The library’s top bar and the Android Auto start screen show each player’s number beside what they’re using: a gamepad, or a phone or tablet used as a controller. This phone is P1 until a gamepad takes over. The order is the one a new game would use, including any seats you chose. Many games only have two seats, or one.
- **Set up the buttons** — The first time a gamepad connects, choose whether its buttons are laid out like Nintendo’s, Xbox’s or PlayStation’s, then press each one BitCaster asks for. Menus then show the right letters, and games get the right buttons even from a gamepad that sends them in another order. Change it any time: **Settings → Controllers**, tap the gamepad, then **Button layout**. Forgetting a gamepad clears its layout.
- **Move or swap** — Tap a seat, then a connected controller, or press a button on the controller you want. If both already have seats, they swap.
- **Pause** — Press **Select** and **Start** together (**−** and **+** on some). A snapshot button, as on Nintendo-style gamepads, may also open and close the menu. Home may go to Android instead.
- **Left stick** — Many PlayStation games only read the d-pad, so a gamepad's left stick works as both there. If a game that uses the stick feels too sensitive, open **Pause → Game options** and turn off **Left stick as d-pad**. The choice is saved for each game.
- **Remove or disconnect** — Tap a connected seat. **Remove from game** keeps the controller connected but out of the game until you choose it again. **Disconnect controller** opens Android’s Bluetooth settings. A phone used as a controller disconnects at once.
- **Three or four players** — Choose **Use 3–4 players** for a compatible NES game. Choose **Use two players** to turn the adapter off.

Android’s picker needs Location services turned on, but the standard build doesn’t request location or internet access. If the picker is unavailable, use the **Bluetooth settings** fallback. Controllers already paired with Android work without granting Nearby devices access.

The bar above the game, on the phone too while you play on a TV or Android Auto, shows each player’s number and what they’re using. It stays visible between turns. The game decides whose turn it is.

Resume and select the multiplayer mode inside the game. Some games check for the adapter at startup. Save your progress before restarting. Seats you choose carry over to the next game, and last until BitCaster closes. A game with fewer seats puts P3 or P4 in an open one, and they get their seat back in the next four-player game. BitCaster also remembers **Use 3–4 players** for each game until it closes. Check the seats after reconnecting identical controllers.

SNES, PlayStation and PlayStation 2 support two players. The controller phone switches to landscape and shows the matching face and shoulder buttons. On PlayStation and PlayStation 2, its on-screen sticks work too when both phones run this version. Game Boy, Game Boy Advance and PSP use one controller port. Link cable and PSP wireless play aren’t supported.

## Use another Android phone as a controller

### Scan to join over Wi-Fi

Both phones need the Android 13+ Linked Play build and the same private Wi-Fi network. Only the host needs the game. No Bluetooth pairing or internet connection is needed.

1. **Host** — Choose **Play with a friend → Host a game**, then pick a game. You can also choose **⋮ → Host this game** on a game in your library. During a game, tap the player number, an empty seat, then **Invite a friend**. Keep the QR code visible only to the person joining.
2. **Guest** — Tap **Play with a friend → Scan to join** in the library, allow camera access and scan the host’s screen. Pick **Gamepad only** or **Linked Play** to see the game too. Sound stays on the host.
3. The game resumes when the guest joins. With this build on both phones, P2 can switch between **Linked Play** and **Gamepad only** from **•••** without scanning again. To disconnect, tap **••• → Disconnect** on the guest or select the seat in **Controllers** on the host. If the host is casting to a TV, a **Gamepad only** guest shows the TV link panel, labeled **WI-FI LINK**.

**Staying together:** with this build on both phones, Wi-Fi guests stay connected when you start or stop casting. To swap games, tap **Pause → Change game** on the host. Everyone keeps their player number, and the guest’s buttons change to suit the new game. A guest waits if the new game has too few players. If the host switches apps, locks the phone or loses Wi-Fi, guests keep their seat for two minutes and rejoin by themselves. **Exit to games** ends the session.

Each code works once for one seat and expires after a minute. Tap **New QR code** to retry. To add more NES players with Four Score, choose **Use 3–4 players**, then an empty seat → **Invite a friend**. P3 and P4 get controls only. If the network blocks connections between devices, choose **Use Bluetooth instead**.

**If your friend doesn’t have BitCaster:** tap **Play with a friend → Friend needs BitCaster?** or **Share BitCaster** in the library’s settings. There are three ways:

- **QR code** — Your friend scans it with their camera. It opens the [BitCaster page](https://lockinflow-sudo.github.io/bitcaster/), which offers the right download for their phone.
- **Share a link** — Sends the same page in a message or another app.
- **Send the app** — Sends the version you have, without your games or saves. Choose Quick Share or another way to send it. Your friend opens the file, allows the install if Android asks, and installs it. No internet is needed with a nearby option such as Quick Share. The other phone needs Android 10 or newer, or Android 13 for a Linked Play build. BitCaster Dev builds don’t offer this one, because the released app can’t update them.

### Bluetooth fallback

Install this build of BitCaster on both phones. Only the host needs the NES, SNES, PlayStation or PlayStation 2 game. You can keep playing on the host screen or cast to a TV. The guest acts as a standard Bluetooth gamepad, so the phones don’t need to share a Wi-Fi network.

1. **Guest** — Choose **Play with a friend → Join over Bluetooth**. Allow Nearby devices when prompted.
2. **Host** — Open an NES, SNES, PlayStation or PlayStation 2 game, then **Pause → Controllers**. Tap an open seat, then **Invite a friend**. Choose **Use Bluetooth instead** if a QR code appears. On the guest tap **Find host phone** and select the host by its Bluetooth name. If the guest can’t find it, tap **Make this phone visible** on the host. Confirm matching codes on both phones.
3. **Guest** — Confirm the host name and choose **Use controller**. Keep BitCaster in the foreground. No input goes to the host before this confirmation.
4. **Host** — The guest takes the seat you tapped. Resume the game. For Robot Hop, press **A** on the guest to join. For a compatible four-player game, enable Four Score before assigning P3 or P4.

If the guest can’t find the host, reverse the search. Tap **Having trouble connecting? → Make this phone visible** on the guest. On the host, tap an open seat, **Pair a new controller**, then **Show all Bluetooth devices**. Keep BitCaster open on both phones. Some Android versions turn visibility off as soon as the system prompt closes.

To reconnect, open **Pause → Controllers** on the host. Tap a seat and choose the guest under **Saved** to keep that seat for it. On the guest, open **Play with a friend → Join over Bluetooth**, tap **Reconnect to** followed by your host’s name, then confirm **Use controller**. BitCaster keeps the last three approved hosts locally and only offers shortcuts for devices still paired in Android. For other paired phones, choose **Having trouble connecting? → Choose a paired device**.

The guest’s top-left badge shows the host’s current player number and color. A separate Bluetooth connection supplies the player number, controller layout and optional Linked Play invitation. If the host lacks Nearby devices access, names are ambiguous, or the connection is unavailable, the badge stays **PAD**. Check **Controllers** on the host for its seat. While the host casts to a TV, the guest’s screen shows the same TV link panel as the host, in its own player colour.

Tap **•••** on the guest to disconnect, or tap its seat on the host, then **Disconnect**. Switching apps or locking the guest phone can end the connection. The host keeps the game and saves.

Controller mode requires Android’s Bluetooth HID Device profile. Some phones don’t support it. Starting it can temporarily disconnect Bluetooth keyboards, mice and other gamepads attached to the guest. If a phone pairs but never appears as an input device, try reconnecting from the guest. A physical gamepad remains an alternative.

## Linked Play preview

For two Android 13 or newer phones, install [BitCaster for Android 13](https://github.com/lockinflow-sudo/bitcaster/releases/latest/download/BitCaster.apk) on both. To build it yourself, add `-PlinkedPlay` to the Gradle command. It asks for network access, which Android requires even for a phone on the same Wi-Fi. Only the process that handles phone connections can use it. The part that runs games can't. Only the host needs the NES, SNES, PlayStation or PlayStation 2 game. For Wi-Fi controls, [scan to join](#scan-to-join-over-wi-fi) and choose **Linked Play**. The steps below use Bluetooth for controls and the invitation. The game picture travels over local Wi-Fi. Sound stays on the host.

1. Connect both phones to the same private Wi-Fi network. On the host, open **Controllers** and connect the other phone as **P2** using the steps above.
2. After P2 confirms **Use controller**, tap **Start Linked Play** in **Controllers** on the host. The host resumes the game.
3. On P2, choose **Join Linked Play** within one minute, or **Controller only** to keep using Bluetooth alone.
4. To stop sharing, open **Controllers** on the host and choose **Stop Linked Play**. P2 can also tap **••• → Stop video**. After a brief Wi-Fi interruption, keep both apps open. Video retries automatically for about ten seconds while the Bluetooth player connection stays active. The picture may soften or update less often during busy scenes to reduce lag. If video stops completely, start a fresh invitation. After P2 stops video, the host may keep the session available for up to 12 seconds for reconnection. Tap **Stop Linked Play** on the host to end the session immediately.

If the button is missing, check that P2 shows a player number, both builds include Linked Play, and the phones have distinct Bluetooth names. Wi-Fi networks that isolate clients, VPNs that carry local traffic and different IPv4 subnets can prevent video. Bluetooth controls can still work. Switching displays or leaving the game can end sharing.

Only the Linked Play build requests `INTERNET` and `ACCESS_NETWORK_STATE`. Android denies the internet permission to its default process, where the emulator runs. The Wi-Fi controller service, video service and guest controller run in a second process in the same app, sharing its user ID and files. The host shares only its game surface. The guest receives the host certificate and a single-session token through the QR code or paired Bluetooth, then connects over TLS. The Linked Play build also requests camera access when you scan. No game files are sent.

## Active Play

Turn on **Active Play** in **Settings**, from the home screen or the pause menu. **Motion → Active Play options** holds the jump and run settings. Hold the phone securely near your chest and wait a moment for the accelerometer to settle. The live preview shows detected actions without sending them to the game.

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

Open the gear on the home screen or **Pause → Settings** during a game. Turn on **Tilt**, open **Motion → Tilt options**, hold the phone at your usual angle, and tap **Set neutral position**. BitCaster remembers that angle separately for each screen rotation. Until you set it, the starting angle on each resume acts as neutral.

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

- Swipe the controller carousel or tap a neighboring system to choose All systems, NES, Game Boy, SNES, PlayStation or GBA. PSP and PS2 appear in the released app and in builds that include their cores. Game Boy includes Game Boy Color. GBA games have A and B, plus L and R above them, and play in either orientation. SNES and PlayStation games play in landscape, with four face buttons and shoulder keys. For a PlayStation game with a `.cue` file, select the `.cue` and all its `.bin` files together in **+ Add**. The library shows the game once, and deleting it removes its tracks. Search covers all systems, including the cartridge in the slot.
- **PRESS TO RESUME** shows the newest autosave for your selected system, or the most recent one overall in All systems. It appears only after a game has an autosave.
- BitCaster compresses manual save states and autosaves on every system. Existing states still load and switch to the compressed format the next time you save to that slot. Older builds can't read compressed states. In-game battery saves keep their original format.
- **SHELFED** counts the remaining games, sorted alphabetically. Press a cartridge to start with its battery save. Use **⋮** to continue an older autosave or delete a game and its saves after confirmation. The confirmation can save a copy of the game first, in case you no longer have the original. The copy doesn't include saves. A PSP game comes back as a `.cso` file, which BitCaster can add again.
- **Settings → Storage**, from the home screen, shows the space each console's games and saves use. Tap a console to see its games and delete any. You can set a **Space limit** of 5, 10, 25 or 50 GB. BitCaster asks before adding a picked or shared game that would go over, and leaves such games in the games folder until there's room. It never deletes games by itself.
- Use **+ Add → Choose files** to import a game or a ZIP containing multiple games. The original files stay on the phone.
- Use **+ Add → Use a games folder** to choose a folder. BitCaster copies in the games in it, up to four subfolders deep, including those in ZIPs, and adds new ones each time you open the app. Android doesn't allow the top of internal storage or the Download folder itself, so make a folder such as `Download/Games`. When the library is empty, **Set up games folder** makes `Download/BitCaster` for you (on Android 10, make it in the picker). BitCaster keeps its own copy of each game, so to save space you can delete the originals. Keep a backup somewhere else, because uninstalling BitCaster deletes its copies. Files that are too large or damaged are skipped and not tried again. A game deleted in BitCaster isn't added again. Open **+ Add** to check the folder now, change it or stop using it. Games already added stay.
- Share a game to BitCaster, or open it with BitCaster from a file manager, to add it. A single game starts right away.

## PlayStation 2

Add an ISO, CHD, CSO v1 or homebrew ELF like any other
game. BitCaster looks inside the file to find its system. A CHD made from a CD
can be a PlayStation or a PS2 game, so BitCaster asks before copying it. The
games folder doesn't ask and adds those as PlayStation. If a CHD is on the wrong
system, open its **⋮** menu and choose **Move to PlayStation 2** or **Move to
PlayStation**. Saves belong to one system and don't move with it.

BitCaster copies the file into private storage and leaves the original in place.
Allow space for the entire file. Compressed discs stay compressed. The import
limit is 9 GiB per disc or 32 MiB for an ELF. A recognized file can still be
incompatible with Play!.

Use the two touch sticks or a physical controller. The core supports two players.
Use a physical pad for L3 and R3. Pause to save or load a state. Exiting to
the library creates a separate autosave. PS2 games share virtual memory cards,
which are kept when you delete a game. Save in-game as well as with
states.
