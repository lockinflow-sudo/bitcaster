# Robot Hop

Robot Hop is a test game made for BitCaster. The NES edition has a scrolling course for one or two players. The Game Boy Color edition keeps the original single-screen challenge for one player.

**Download:** [NES version](https://raw.githubusercontent.com/lockinflow-sudo/bitcaster/main/demo/Robot%20Hop.nes) · [Game Boy Color version](https://raw.githubusercontent.com/lockinflow-sudo/bitcaster/main/demo/Robot%20Hop.gbc)

If you already have the original NES demo, rename the new file to `Robot_Hop_Relay_Ridge.nes` before importing. This gives the new game separate saves and keeps old snapshots out of the new level.

Then tap **+ Add** in BitCaster and pick the file from your downloads.

In the GitHub app, use the links above. The app can't download files from the file list. If a link doesn't start a download, hold it and open it in your browser.

## Relay Ridge on NES

![Two robots jumping over crates and a patrol bot on Relay Ridge](../docs/images/relay-ridge.png)

Play solo or invite a second player. Put your gamepad in pairing mode, open **Pause → Multiplayer → Pair controller** and select it in the Android picker. You can also plug in a USB controller. Connect while Multiplayer is open for automatic P2 assignment, or tap **Use … as P2** if already connected. Resume and press A on that controller to join. Leave Four Score off. P1 starts purple and P2 starts yellow.

The input rows at the top light up separately. Try walking in opposite directions and jumping at different times. Either robot can lead the camera. A robot that falls behind gets a lift back into view.

Jump over crates, collect gems and land on patrol bots to bounce. A side hit knocks you back and makes you briefly invincible. Both robots share a score. Reach the checkered flag with either robot to clear the level. Press **Start** to play again.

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
