<h1><img src="branding/3comp-banner.svg" width="100%" alt="3comp"></h1>

**3DS games, recompiled to run natively on Android handhelds.**

[Download](../../releases) · [The games](#the-games) · [Tested games and enhancements](#tested-games-and-enhancements) · [Install](#install) · [Coming from EmblemDS or ExaltDS](#coming-from-emblemds-or-exaltds) · [Known issues](#known-issues) · [Recall Fate](#recall-fate-awakening) · [HD textures](#hd-textures) · [HD cutscenes](#hd-cutscenes-experimental)

3comp takes your own copies of 3DS games and turns their code into native ARM64 on your device. There is no 3DS processor being emulated while you play, so a game has room to run at up to 4× resolution, in 16:9, and at a steady 60 fps where the original dropped frames, on both screens of a dual-screen handheld.

Built first for two dual-screen handhelds, the **AYN Thor** and the **Retroid Pocket Duo**. Single-screen handhelds and phones get a one-screen layout and on-screen controls; they have had less testing.

3comp was called **EmblemDS** while it played Fire Emblem, and **ExaltDS** before that. It updates in place over both and keeps your saves, settings, mods and texture packs: see [Coming from EmblemDS or ExaltDS](#coming-from-emblemds-or-exaltds).

3comp contains **no game files**. You need your own legally obtained, decrypted copy of each game you play.

> **Status:** early. Every 3DS game should install and start, but most haven't been tested: see [Tested games and enhancements](#tested-games-and-enhancements).

## The games

![The game picker on two screens: Fire Emblem Fates with its details and options on the top screen, and the library of cartridges on the touch screen](docs/screenshots/3comp-picker.jpg "The game picker on the AYN Thor: the chosen game on the top screen, your library on the touch screen")

The game picker shows every game you've set up, with its cartridge and art taken from your own copy: the chosen game and its options on the top screen, your library on the touch screen, and both together on a single screen. Choose one and press A to play. L and R turn the pages, X opens the game's options and Y its mods and textures. Hold a cartridge to move it, or drop it on another to put both in a folder you can name. The gear holds 3comp's own settings, such as the light or dark look, the moving background, the grid's size and the menu music. In game, **Switch or add game** in the sidebar goes back to the picker (save first: unsaved progress is lost).

**Every game:** up to 4× resolution, 16:9 where the game supports it, HD texture packs made for Citra or Azahar, mods, save states, fast forward, and setup on the microSD card. A game's update is installed from your own `.cia` file, encrypted or decrypted (3comp decrypts it on the device), and DLC from your own decrypted `.cia`.

## Tested games and enhancements

Every 3DS game should install and start in 3comp, but **not every game has been tested**. Only the games that received enhancements of their own were tested further, and even those haven't all been played from start to finish. Expect bugs, most of all in a game that isn't in this table. If you try one, tell us how it went: see [Reporting a bug](#reporting-a-bug).

The Fire Emblem games and Pokémon X, Y, Omega Ruby and Alpha Sapphire have had the most play.

| Game | Release | 16:9 | 60 fps | Other enhancements |
| - | - | :-: | :-: | - |
| Fire Emblem Awakening | US, European | ✅ | Combat | No glow, Recall Fate, feet mod, Bonus Box, HD cutscenes |
| Fire Emblem Echoes: Shadows of Valentia | US | ✅ | Combat | No glow, HD cutscenes |
| Fire Emblem Fates: Special Edition | US | ✅ | Combat | HD cutscenes |
| Pokémon X, Y | US | ✅ | ✅ | One-screen layout, No Outlines |
| Pokémon Omega Ruby, Alpha Sapphire | US | ✅ | ✅ | One-screen layout, No Outlines |
| Pokémon Sun | US | ✅ | ✅ | One-screen layout ¹, No Outlines, skip cutscenes |
| Pokémon Moon | US | ✅ | ✅ | No Outlines, skip cutscenes |
| Pokémon Ultra Sun | US | ✅ | ✅ | One-screen layout, No Outlines, skip cutscenes |
| Pokémon Ultra Moon | US | ✅ | ✅ | One-screen layout ¹, No Outlines, skip cutscenes |
| Pokémon X Legacy, Y Legacy ² | ROM hack | – | – | One-screen layout |
| Super Smash Bros. for Nintendo 3DS | US | ✅ | – | – |
| Kirby: Triple Deluxe | US | ✅ | – | – |
| Kirby: Planet Robobot | US | ✅ | – | – |
| Paper Mario: Sticker Star | US | ✅ | – | – |

- **16:9** draws a wider view of the top screen's 3D, instead of stretching the picture.
- **60 fps** is for games that draw at 30 on a 3DS. *Combat* means the battles. A dash means the game keeps its own frame rate, which is already 60 in some games.
- The Pokémon enhancements are made for the cartridge release and for its last update: 1.5 for X and Y, 1.4 for Omega Ruby and Alpha Sapphire, 1.2 for the others. Omega Ruby, Y, Sun, Moon and Ultra Moon haven't been played with that update yet.
- ¹ Only without the game's update installed.
- ² Patch your own cartridge with the hack's patcher.

These were also set up and started on a handheld, without enhancements of their own: New Super Mario Bros. 2, Mario Kart 7, Persona Q, Animal Crossing: New Leaf, Luigi's Mansion, and The Legend of Zelda: Ocarina of Time 3D and A Link Between Worlds.

The app also offers **60 FPS** codes from the community for Super Mario 3D Land, Majora's Mask 3D, Tomodachi Life and Shin Megami Tensei IV (US), and for Yo-kai Watch, Yo-kai Watch 2: Psychic Specters, Final Fantasy Explorers and Inazuma Eleven GO: Chrono Stones Thunderflash (European). They haven't been tested in 3comp and make the game, or parts of it, run too fast, so they are off until you turn them on.

Another region's release of a game in the table should also install, but without these enhancements. The table grows as more games get them.

In the picker, a game's badge says **Playable**, **In-game** or **Untested**. It comes from the [compatibility list](COMPATIBILITY.md), which includes results from Zakuro, the project 3comp is built on.

## Recall Fate (Awakening)

![](docs/screenshots/exaltds-recall-fate.jpg "Recall Fate listing the actions of a turn")

Fire Emblem is a game of consequences, and sometimes you want to see how it would have gone. In Awakening, Recall Fate adds a new entry to the battle map menu, similar to Mila's Turnwheel or Engage's Time Crystal, that lists every turn and every action of the current battle, each named after what happened: pick one and the battle returns to just before it.

- Go back to before any earlier action or turn, not only the last one.

- Rewind the last five turns of a battle.

- It sits in the game's own battle menu, in the game's own style.

![](docs/screenshots/exaltds-recall-fate-intro.jpg "Robin and Chrom's introduction to Recall Fate")

A short scene between Robin and Chrom introduces it the first time you reach the world map.

Recall Fate (Naga's Tear) is on by default. You can turn it off during setup, or later in the sidebar (this needs a restart). It's still experimental, so keep regular saves as you normally would.

## Pokémon at 60 fps

The Gen 6 and Gen 7 Pokémon games draw many scenes at 30 fps on a 3DS. 3comp runs their own game logic at 60 with small changes to the game's code, so the overworld and battles move at 60 at the original speed, with no frame interpolation. On a single display, the one-screen layout fills the screen with the top picture and brings in the touch screen when the game needs it: menus float over the picture, the Bag and Party sit beside it, and a battle's moves are buttons over the picture.

## HD textures

![](docs/screenshots/hd-awakening.jpg "Awakening: a conversation with the original textures and with an HD texture pack")

![](docs/screenshots/hd-echoes.jpg "Shadows of Valentia: a conversation with the original textures and with an HD texture pack")

![](docs/screenshots/hd-fates.jpg "Fates: a conversation with the original textures and with an HD texture pack")

The same moment with the original textures and with an HD texture pack, at 4× resolution on the AYN Thor; below each, one face enlarged.

Every game takes an HD texture pack made for Citra or Azahar. The packs shown above are on GameBanana:

- **Awakening:** [Amateur Awakening HD](https://gamebanana.com/mods/400809) by L498
- **Shadows of Valentia:** [FE Echoes: SoV HD Texture Pack](https://gamebanana.com/mods/506672) by ilikepizza107
- **Fates:** [Combined HD Pack for Fates](https://gamebanana.com/mods/351105) by Zoran501

To use one, open a game's **Mods / Textures**, choose **Import texture pack…**, then pick the pack's folder, ZIP or 7z.

## HD cutscenes (experimental)

The Fire Emblem games' anime cutscenes are 400×240 video on the 3DS. If you have your own HD copy of them, such as a rip of the *Fire Emblem: HD Movie Collection* Blu-ray (from Japan's *Valentia Complete* set) or another recording, 3comp can play your HD version in their place, in all three games. The 3D cutscenes stay as they are.

- **Nothing is included.** 3comp ships no cutscenes, video files or pictures from the games. It only uses the video you choose and your own game file.

- **Import once per game.** Open the game's **Mods / Textures**, choose **HD movies from your video** and pick the video. 3comp decodes the game's own movies from your copy and finds each of them in your video: where it starts, any black bars, the framing, the frame rate and the brightness.

- **While you play,** 3comp recognises each frame of a movie as the game plays it and draws your HD frame of the same moment over it. The game's own sound and subtitles stay. Anything your video doesn't have plays as the original.

- **What video works:** one file holding a game's movies, in any order, with other footage between them allowed. MP4, MKV, TS or AVI with H.264, HEVC, MPEG-2 or VP9 video, progressive or interlaced. The HD clips take about 0.6 GB per game; **Remove HD movies** deletes them.

## Clean, bright 3D

The glow effect in Awakening and Shadows of Valentia adds a haze around bright areas, and at higher resolutions it gets heavier. The **No glow** option removes it, so characters and grass stay crisp without the scene going dull. In the Gen 6 and Gen 7 Pokémon games, **No Outlines** removes the black outlines around characters.

![](docs/screenshots/exaltds-no-glow.jpg "The same scene with the original glow and with No glow")

## Requirements

|  |  |
| - | - |
| **Device** | 64-bit ARM, Android 11 or newer, Vulkan 1.3. Tested on the AYN Thor and the Retroid Pocket Duo (two screens) and the Retroid Pocket 6 (one screen). |
| **Games** | Your own decrypted `.3ds`, `.cci` or `.cia` of each game. The enhancements are for the releases in [the table](#tested-games-and-enhancements). A game's update as a `.cia` file (encrypted or decrypted) and DLC as a decrypted `.cia`, optional. |
| **Storage** | Per game: its size plus about 1 GB free during setup (more if your device copies the game instead of linking it); its size plus about 0.3 GB after. |
| **Memory** | 6 GB of RAM minimum; 8 GB or more recommended. Setup starts as many compilers as memory allows. |

## Install

<img src="branding/3comp-icon.svg" width="96" align="right" alt="3comp's icon: three overlapping screens on navy blue">

1. Download the latest APK from the [Releases page](../../releases).

2. Install it. Later versions update from **Check for updates** (in the picker's settings, or in the sidebar in game); install over the app, **don't uninstall first** or you lose your saves.

3. Open 3comp and add a game. Setup goes one step at a time: your game file, its update and DLC if you have them, any HD texture packs and mods, then internal storage or the microSD card. Check the summary and press **Set Up**. If you played the game in Azahar, the first step can bring its save along. To add an update later, choose **Install an update from a file** on the game's page.

   ![The setup steps for Mario Kart 7: Select Game, Updates and DLC, Extras, Storage Location, Summary, and the game's code compiling](docs/screenshots/3comp-setup.jpg "Setting up a game, step by step")

4. Setup copies the game into the app and recompiles its code for your device. On the AYN Thor this takes about 5 to 20 minutes for most games, but a very large one can take much longer: Monster Hunter Generations took close to two hours. Keep 3comp open and the device charging. You can delete your own copy of the game file afterwards.

5. Press **Play**. Settings, mods, texture packs and save states are in the sidebar: press Back in game.

## Coming from EmblemDS or ExaltDS

3comp is the next version of the same app. Install it over EmblemDS or ExaltDS, or choose **Check for updates** in EmblemDS. **Don't uninstall EmblemDS first**: Android deletes an app's saves when it is uninstalled.

- **Kept:** your games and their setups, in-game saves, save states, settings and controls, mods, texture packs, HD cutscenes, GPU drivers, and games on the microSD card. Nothing is copied or moved.
- **Before you update (recommended):** on each game's page, export its saves as a ZIP, so you have a copy outside the app.
- **ExaltDS 0.1.x:** Check for updates takes you to EmblemDS 1.0 first; check again from there to reach 3comp.
- **The first time you open a game's page,** it may suggest **Update the game's code**. Your game plays without it. When you choose it, it recompiles the whole game once (up to 15 minutes; keep the device charging), without needing your game file again.
- **Changed controls:** if you never set them yourself, the L2 and R2 triggers are now fast forward (R2 faster, L2 slower) instead of ZL and ZR. Games that use ZL and ZR, such as Smash, need the triggers set back under Controls. A fast-forward button you bound now switches fast forward on and off instead of acting while held; **Fast Forward** in the sidebar changes that.
- **Mods:** a mod with a broken code patch or exheader now stops the game from starting, with the mod's name on the game's page. Turn that mod off under **Mods / Textures**.
- **Diagnostic logs** are now saved to `Download/3comp_logs` (older ones stay in `Download/exaltds_logs`).

## Known issues

See the release notes of each version on the [Releases page](../../releases) for the current list.

## Privacy

3comp sends no telemetry. Update checks ask GitHub for the latest release and send nothing else.

## Reporting a bug

Open an [issue](../../issues), and attach a log to every crash, freeze, slowdown, graphics or sound report, and say which game it was. 3comp keeps the last five minutes of each game's log, with the game's settings, and saves it to `Download/3comp_logs` on your device:

- `3comp_<game>_<title ID>_last5min.txt` when you close the game or leave it (Home, the recent apps, the screen turning off), replaced each time;
- after a game crashed, froze or was closed by Android, a file with `crash`, `hang` or `killed` and the time in its name, saved the next time you open 3comp, together with that run's system log (`3comp_crash_…`).

If the game freezes, choose **Save diagnostic log** in the sidebar before you close it. Nothing is uploaded. The logs contain app file paths and file names, so read them before you share them.

## Building

3comp is built from this repository (a fork of [Zakuroishi](https://github.com/Sekyleky/Zakuroishi), whose own README is [docs/zakuroishi.md](docs/zakuroishi.md)) on Windows with `android/scripts/build-windows.ps1 -Flavor exalt`, the Android SDK and NDK, a JDK, Python, git and Rust 1.95. The on-device compiler comes from `android/exalt/clang-kit.py`. The first build downloads the library that decrypts game updates ([android/cia3ds](android/cia3ds/README.md)). HD cutscene import needs FFmpeg for Android: build it with `android/scripts/build-ffmpeg.sh` and pass its folder to `build-windows.ps1` as `-FFmpeg <folder>`. A release build (`-ReleaseVersion <version>`) also checks the version code against the released tags, so fetch the tags first.

## Credits and licenses

3comp is built on [Zakuroishi](https://github.com/Sekyleky/Zakuroishi) and [Zakuro](https://github.com/fearkov/zakuro) (MIT), with game code recompiled by [3dsrecomp](https://github.com/fearkov/3dsrecomp) (MIT). The feet mod is from the [Fire Emblem: Awakening recompilation project](https://github.com/Zelkin1/fe-awakening-recomp) (MIT). The on-device compiler is [LLVM/Clang](https://llvm.org/) (Apache-2.0 with LLVM exceptions), as built for Android by [Termux](https://github.com/termux/termux-packages). HD cutscene import decodes video with [FFmpeg](https://ffmpeg.org/) (LGPL-2.1-or-later, shipped as its own unmodified libraries). The one-screen layout's scene reading, move text and battle buttons for the Gen 6 and Gen 7 Pokémon games (`crates/oras-mods/src/scene.rs`, `gen6_text.rs`, `battle_buttons.rs`) are based on PokeDaisy by Lidor Itzhari - https://pokedaisy.com (GPL-3.0, see `crates/oras-mods/NOTICE`), so 3comp as built and released is conveyed under the GPL-3.0; the rest of this repository is MIT. The picker's font is Cal Sans Text UI (SIL Open Font License), and its music is from VOiD1 Gaming's [Free Game Menu Music Pack](https://www.void1gaming.com). All notices, including the libraries the compiler needs and the Rust crates, are in [`android/exalt/THIRD_PARTY_NOTICES.md`](android/exalt/THIRD_PARTY_NOTICES.md) and in the app's `assets/licenses`.

Not affiliated with Nintendo, The Pokémon Company, Intelligent Systems or any game's publisher. Nintendo 3DS and Fire Emblem are trademarks of Nintendo; Pokémon is a trademark of Nintendo, Creatures Inc. and GAME FREAK inc.
