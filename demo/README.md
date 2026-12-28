# Robot Hop

Robot Hop is a test game made for BitCaster. The NES edition has a scrolling course with power-ups for one to four players. The Game Boy Color edition keeps the original single-screen challenge for one player.

**Download:** [NES version](https://raw.githubusercontent.com/lockinflow-sudo/bitcaster/main/demo/Robot%20Hop.nes) · [Game Boy Color version](https://raw.githubusercontent.com/lockinflow-sudo/bitcaster/main/demo/Robot%20Hop.gbc)

If you already have an older NES version, rename the new file to `Robot_Hop_4P.nes` before importing. This gives it separate saves. A save from an older version won't work in this one.

Then tap **+ Add** in BitCaster and pick the file from your downloads.

In the GitHub app, use the links above. The app can't download files from the file list. If a link doesn't start a download, hold it and open it in your browser.

## Relay Ridge on NES

![Four robots on Relay Ridge, two of them with power-ups over their heads](../docs/images/relay-ridge.png)

Play solo or with up to three friends. Put your gamepad in pairing mode, open **Pause → Controllers**, tap **P2**, then **Pair a new controller** and select it in the Android picker. You can also use another phone as the gamepad. Resume and press A on that controller to join.

For three or four players, choose **Use 3–4 players** in **Controllers** first, then fill the P3 and P4 seats. Until then, the game shows **OFF** next to P3 and P4. The robots start in BitCaster's player colors: P1 mint, P2 coral, P3 yellow and P4 purple. Players can join in any order, at any time.

The input rows at the top light up separately. Try walking in opposite directions and jumping at different times. Any robot can lead the camera. A robot that falls behind gets a lift back into view.

Jump over crates, collect gems and land on patrol bots to bounce. A side hit knocks you back and makes you briefly invincible. Everyone shares one score. Reach the checkered flag with any robot to clear the level. Press **Start** to play again.

### Power-ups

Jump into a floating ball to use it. It lasts ten seconds, and its symbol stays over your robot's head, blinking when it's about to run out. A patrol bot's hit takes it away, unless it's a star. Each ball works once, for whoever gets there first.

| Ball | What it does |
| --- | --- |
| Star (yellow) | Patrol bots can't hurt you. Touch one to smash it |
| Spring (mint) | Jump higher, up to the gems in the sky |
| Bolt (coral) | Walk and run faster |
| Magnet (purple) | Pulls in nearby gems at any height |

## Controls

| Button | What it does |
| --- | --- |
| Left, Right | Walk |
| B | Hold to run |
| A | Jump |
| Select | Change the robot's color |
| Start | Turn the music on or off |

## What to check

- **Buttons:** each name at the top lights up while you hold that button. Try two or three at once.
- **Sound:** you should hear a steady tune, plus a sound when you jump or collect a gem.
- **Save and Load:** save, collect another gem, then load. **SCORE** (NES) or **GEMS** (GBC) goes back to what it was.
- **Resume:** leave the app, close it and resume. The robot should be where you left it.
- **The game's own save:** choose **Restart game**. **SCORE** (NES) or **GEMS** (GBC) goes back to 0 and **BEST** stays. Loading an older save also brings back the **BEST** from that save.

## Change it

The source is in [src](src). You need Python 3, [cc65](https://cc65.github.io) and [RGBDS](https://rgbds.gbdev.io). We used RGBDS 1.0.4.

```sh
demo/src/build.sh
```

`art.py` draws the graphics and sets the notes, `nes.s` is the NES game and `gbc.asm` is the Game Boy Color game. The NES level layout, collision heights, enemy locations and artwork are generated together in [course.py](src/course.py).

The Game Boy Color file leaves out Nintendo's logo, so it runs in BitCaster but won't start on a real Game Boy Color.

Robot Hop is licensed under [GPL-3.0](../LICENSE), like the rest of BitCaster.
