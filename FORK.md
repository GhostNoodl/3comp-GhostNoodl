# Personal fork of 3comp

A personal fork of [teton-dev/3comp](https://github.com/teton-dev/3comp) with three quality-of-life additions. Everything
else is 3comp 1.0.0 as released; see [README.md](README.md).

## What it adds

### Set up a folder of games

Gear (settings page) > **Set up a folder of games**, or **Set up a folder of games** on the Add a game page.

Choose the folder your games are in. 3comp looks through it and four levels of subfolders for `.3ds`, `.cci`, `.cxi` and
`.cia` files, reads which game each one is, and lists them: name, region, compatibility rating, whether it is set up
already, and the update and DLC `.cia` it found for it. Tick the games, choose where new ones go, and press **Set Up**.
They are built one after another with the same setup a single game gets. A game that fails is reported and the next
one goes on; **Stop** ends the one in progress and leaves the rest.

- Updates found are off unless you tick **Install the updates found**: an update makes a build much longer, and some
  enhancements are made for particular versions.
- The folder is remembered, so **Look through … again** finds games you add later.
- Code: `LibraryScan.java` (finding and matching), `BatchSetup.java` (the page and the run), wired into `ExaltHome.java`.

### Carrying on, and seeing that it works

A run's games that aren't done yet are kept. If you stop a run, or the app is closed in the middle of one, the folder
page (and the game list's settings) offers **Carry on with the games left**: it sets up the rest with the choices the
run was started with, without reading the folder again. The game it was in the middle of starts over. While a run
works, a clock under the status line shows how long the run, the game and the current step have taken, so a slow build
(20 minutes on one step is normal for a large game) doesn't look stuck.

### Where games go, moving and deleting them

In the game list's settings, under **Games**:

- **New games go on**: internal storage or the microSD card. Both setups start from it and can still be told otherwise.
- **Move all games to the microSD card** / **to Internal Storage**: one after another, with a Stop. A game that
  doesn't fit is left where it is and listed. On the card, games are in 3comp's own folder
  (`Android/data/io.github.exaltds/files/games`): Android lets an app run games only from there. Code and saves
  always stay on internal storage.

On a game's options (X): **Move to microSD card** (3comp's own) and **Delete game**. Deleting takes the game's file,
code, DLC, update, textures, HD movies, mods, kept build files and shader cache; your own game files are never
touched. Its saves and settings stay unless you choose **Delete the game and its saves**, which asks again.

### Mods and HD texture packs found online

A game's **Mods / Textures** (Y) > **Find mods and HD textures on GameBanana**.

3comp finds the game's page on GameBanana, lists its HD texture packs first and then its other mods, and lets you
search by words. Choose a mod and one of its files: it is downloaded, checked against GameBanana's size and MD5, and
then imported exactly as an archive you pick yourself. After a game is set up, the result also says whether GameBanana
has packs for it.

- Nothing is installed by itself: you always choose the mod and the file.
- Only ZIP and 7z files are downloaded; files flagged by GameBanana's scan and mods marked for adults are left out.
- What is sent to GameBanana: the game's name, then its page number and your search words. Nothing else.
- Gear > **Look for mods and HD textures online** switches all of it off.
- Code: `ModSearch.java`, and the online list in `GameMenus.java`.

RAR archives: a mod packed as a .rar (RAR 4 or RAR 5) is unpacked like a 7z, whether downloaded here or picked from
the device. The reader is the `rar-reader` crate (safe Rust, a port of libarchive's readers). What it can't open is
said plainly: archives with a password, in several parts, solid RAR 4 archives, and RAR 7's newer compression. Unpack
those on a computer and import the folder.

Downloads: GameBanana's file servers give one connection about 1 MB/s at best, and at times one slows to a crawl or
stops. So a file is fetched in 4 MB parts over four connections; a part whose connection fails or crawls is asked for
again from where it got to; the line shows the speed and when it is reconnecting; and the screen stays on. What was
fetched is kept: after a failure or Stop, choosing the same file again carries on instead of starting over.

### Fire Emblem Fates on one screen

Fates: Special Edition (US) can use the **One screen** layout: a game's settings > Display > **Screen layout**. The top
screen fills the display and the touch screen comes in when the game shows something on it:

- in the lower right corner, at half the height, for what is read: the card of the unit under the cursor, the unit list,
  battle forecasts, and fights up to the EXP bar and level-up;
- in the middle, larger, for what is touched or read through: tutorials, messages, the conversation log, My Castle and
  the avatar creator.

A touch beside it sends it away until the game shows something else. What tells the scenes is ported from
[Haiku](https://github.com/tyle-beep/Haiku) (MIT). Not yet played through on a device.

- Code: `crates/oras-mods/src/fates.rs` (what the game shows), `one_screen.rs` (`Director`, when it comes and goes),
  `crates/zakuro-gpu/src/backend/mod.rs` (`ScreenLayout::OneScreenCorner`, where it goes).

### Settings for all games

Gear > **All games**.

Resolution, 16:9, HD textures, Fire Emblem's 60 fps combat and No glow, picture filter, frame interpolation, half-res
bottom screen, FPS counter, device HUD, touch controls, button layout, fast-forward trigger and mute. A press puts every
set-up game that has the setting into the next state, and games set up later start with it. A game can still be
changed by itself; the line then reads **Mixed**. Changes apply the next time a game starts.

- Code: `GlobalSettings.java`, shown by `GamePicker.java`, applied to new games in `Exalt.firstSetup`.

## Other differences from 3comp

- **Check for updates** is off (`android/exalt/res/values/exalt.xml`): a build you sign yourself can't take the official
  release APK.
- The version reads `1.0.0-fork.1`.

## Installing over the official app

The fork keeps 3comp's app ID, but it is signed with your own key, so Android will not install it over the official
app. **Export each game's saves first** (the game's page > Export in-game saves), uninstall 3comp, install the fork, set
your games up again (the folder setup does them all), then restore the saves. Keep the signing key your first build
makes (`build/android-windows/private-signing`): later builds signed with it update in place and keep everything.

## Building

As 3comp is built ([README](README.md#building)): on Windows,

```powershell
./android/scripts/build-windows.ps1 -Flavor exalt
```

with the Android SDK and NDK r27c, a JDK, CMake, Python, git and Rust 1.95. Add `-FFmpeg <folder>` for HD movie import.

## Checks

`android/app/tests/ForkFeaturesCheck.java` checks the parts that need no device (220 checks). Compile it with the app's
sources and the platform `android.jar` on the classpath and run `io.github.zakuro.android.ForkFeaturesCheck`.
