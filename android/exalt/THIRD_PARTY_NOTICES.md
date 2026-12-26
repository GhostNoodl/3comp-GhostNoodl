# 3comp third-party notices

3comp contains no game files or firmware. Everything taken from a game (its code, the feet models,
Naga's Tear's scripts and messages, the picker's labels and banners) is built or read on the player's
device from the player's own copy.

3comp includes code based on PokeDaisy (GPL-3.0-only, see the PokeDaisy row and
`assets/licenses/ORAS-MODS-NOTICE.txt`), so the app as a whole is conveyed under the GNU General
Public License, version 3 (`assets/licenses/GPL-3.0.txt`). The complete source of each release is
published with that release on GitHub.

| Component | Where | License |
| --- | --- | --- |
| [Zakuro](https://github.com/fearkov/zakuro) | the emulator runtime | MIT |
| [Zakuroishi](https://github.com/Sekyleky/Zakuroishi) | the Android app 3comp is built from | MIT |
| [3dsrecomp](https://github.com/teton-dev/3dsrecomp) (e5d98af, a fork of [fearkov/3dsrecomp](https://github.com/fearkov/3dsrecomp)) | recompiles the game's code on the device | MIT |
| [PokeDaisy](https://pokedaisy.com) | the one-screen layout's scene reading for the Gen 6 and Gen 7 Pokémon games, and move text and battle buttons for Gen 6 (`crates/oras-mods/src/scene.rs`, `gen6_text.rs`, `battle_buttons.rs`, ported to Rust; see `crates/oras-mods/NOTICE`). Based on PokeDaisy by Lidor Itzhari - https://pokedaisy.com | GPL-3.0-only, with the attribution term of its NOTICE |
| [Haiku](https://github.com/tyle-beep/Haiku) 1.4.4 | the one-screen layout's scene reading for Fire Emblem Fates: Special Edition (`crates/oras-mods/src/fates.rs`, from its `bottom_scene.rs`; see `crates/oras-mods/NOTICE`). Copyright (c) 2026 Haiku contributors | MIT |
| [Fire Emblem: Awakening recompilation project](https://github.com/Zelkin1/fe-awakening-recomp) 1.0.17 | the feet mod's model builder (`crates/exalt-mods/src/feet`, `src/lz.rs`, unchanged; see `crates/exalt-mods/NOTICE.md`) | MIT |
| [LLVM/Clang and LLD](https://llvm.org) 21.1.8, built for Android by [Termux](https://github.com/termux/termux-packages) | the on-device compiler (`lib/arm64-v8a/libexalt-clang.so`, `libexalt-ld-.so`, `libLLVM.so`, `libclang-cpp.so`, `libc++_shared.so`, clang's headers and builtins in `assets/clang-kit.zip`) | Apache-2.0 with LLVM exceptions (`assets/licenses/LLVM.txt`) |
| Android NDK r27c sysroot (C headers, crt objects, libc/libm/libdl stubs, libunwind) | `assets/clang-kit.zip` | Apache-2.0 and BSD-style (AOSP), Apache-2.0 with LLVM exceptions (libunwind) |
| [libffi](https://github.com/libffi/libffi) 3.8.2 | `libffi.so` | MIT |
| [zlib](https://zlib.net) 1.4 | `libz_1.so` (renamed from libz.so.1) | zlib |
| [Zstandard](https://github.com/facebook/zstd) 1.6.0 | `libzstd_1.so` (renamed from libzstd.so.1) | BSD-3-Clause |
| [libxml2](https://gitlab.gnome.org/GNOME/libxml2) 2.15.4 | `libxml2_16.so` (renamed from libxml2.so.16) | MIT |
| [GNU libiconv](https://www.gnu.org/software/libiconv/) 1.19.1 | `libiconv.so`, `libcharset.so` | LGPL-2.1-or-later |
| [FFmpeg](https://ffmpeg.org) 7.1.1 | HD cutscene import's video decoding: `libavformat.so`, `libavcodec.so`, `libavfilter.so`, `libswscale.so`, `libavutil.so` (used through `libexalt_ffmpeg.so`, `crates/zakuro-android/ffmpeg/hdmovies.c`, MIT) | LGPL-2.1-or-later (`assets/licenses/FFMPEG.txt`) |
| [libandroid-glob](https://github.com/termux/termux-packages/tree/master/packages/libandroid-glob) 0.6 | `libandroid-glob.so` | BSD-3-Clause |
| [Cal Sans Text UI](https://github.com/calcom/sans-ui) (d7051f4), by Mark Davis for Cal.com | the game picker's font (`assets/fonts/CalSansTextUI-{Regular,Medium,SemiBold,Bold}.ttf`, unchanged) | SIL OFL 1.1 (`assets/licenses/CAL-SANS-UI.txt`) |
| [Free Game Menu Music Pack](https://www.void1gaming.com) by VOiD1 Gaming ("Poseidon's Realm", "New Morning, New Sun") | the game picker's background music, bundled in the app as `assets/menu_music/track{1,2}.flac` (lossless, unchanged audio). Converted by `android/exalt/encode-menu-audio.py` into `android/exalt/assets/menu_music/`, which the build bundles | VOiD1 Gaming's Game Asset License: use inside an app is allowed, selling or redistributing the asset files on their own is not (`assets/licenses/MENU-MUSIC.txt`) |

The compiler's libraries are Termux's packages (`android/exalt/clang-kit.py` lists them with their
SHA-256), unchanged except that the library names `libz.so.1`, `libzstd.so.1` and `libxml2.so.16`
are rewritten, where files name them, to names of the same length, because Android installs only
`lib*.so` files from an app. The packages' copyright files are in
`assets/licenses/CLANG-KIT-LIBRARIES.txt`. Zstandard is BSD-3-Clause or GPL-2.0 and its package carries
neither text; 3comp uses it under the BSD license, whose notice there is upstream's LICENSE (v1.6.0).
libiconv's package has none, and the LGPL-2.1 text is in `assets/licenses/FFMPEG.txt`.

GNU libiconv is under the LGPL: it is shipped as its own shared libraries, unmodified, which can be
replaced. Its source is at <https://ftp.gnu.org/pub/gnu/libiconv/libiconv-1.19.1.tar.gz>, and Termux's
build recipe at <https://github.com/termux/termux-packages/tree/master/packages/libiconv>.

Each Rust crate 3comp links keeps its own license; `assets/licenses/RUST-CRATES.txt` has their texts
(written at build time by `android/scripts/rust-licenses.py` from `Cargo.lock`).

The game picker's cartridge is based on "3DS Cartridge"
(<https://sketchfab.com/3d-models/3ds-cartridge-e075af04a56f4d31bbd7d92365f1d8fc>) by SGLilac
(<https://sketchfab.com/SGLilac>), licensed under CC BY 4.0
(<http://creativecommons.org/licenses/by/4.0/>). Changed: converted to a mesh by
`android/exalt/cart3ds.py`, and the model's sample label and back stamp are painted over; each game's
label is drawn from the player's own copy of the game. `assets/licenses/3DS-CARTRIDGE-MODEL.txt`
repeats this credit.

Nintendo 3DS and Fire Emblem are trademarks of Nintendo; Pokémon is a trademark of Nintendo, Creatures
Inc. and GAME FREAK inc. 3comp (formerly EmblemDS and ExaltDS) is not affiliated with Nintendo, The
Pokémon Company, Intelligent Systems or any game's publisher.


FFmpeg is under the LGPL: its libraries are shipped as their own shared libraries, built unmodified
from <https://ffmpeg.org/releases/ffmpeg-7.1.1.tar.xz> by `android/scripts/build-ffmpeg.sh` (which gives
the configure options; `assets/licenses/FFMPEG.txt` repeats them with the license), and can be replaced.
3comp ships no video: HD cutscenes are made on the device from the player's own video and game file.
