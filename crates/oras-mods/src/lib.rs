//! Game-code overrides for the Gen 6 and Gen 7 Pokémon games, compiled
//! into title.so with the game's own code (3dsrecomp's overrides). Nothing of the game is shipped.

pub mod battle_buttons;
mod fates;
pub mod gen6_text;
pub mod one_screen;
pub mod scene;

/// The program IDs of Omega Ruby and Alpha Sapphire (USA).
pub const TITLES: [u64; 2] = [OMEGA_RUBY, ALPHA_SAPPHIRE];

const OMEGA_RUBY: u64 = 0x0004_0000_0011_C400;
const ALPHA_SAPPHIRE: u64 = 0x0004_0000_0011_C500;
const POKEMON_X: u64 = 0x0004_0000_0005_5D00;
const POKEMON_Y: u64 = 0x0004_0000_0005_5E00;
const SUN: u64 = 0x0004_0000_0016_4800;
const MOON: u64 = 0x0004_0000_0017_5E00;
const ULTRA_SUN: u64 = 0x0004_0000_001B_5000;
const ULTRA_MOON: u64 = 0x0004_0000_001B_5100;
/// Fire Emblem Fates: Special Edition (USA): no overrides, only the one-screen layout.
const FATES_SPECIAL: u64 = 0x0004_0000_0017_9800;

/// Native 60 fps: a picture on the refresh the game draws nothing on, with the state halfway
/// between two of its ticks (docs/oras-60fps-research.md). Written at Alpha Sapphire's addresses.
const ORAS_NATIVE60: &str = include_str!("../overrides/native60.c");

/// The same for X and Y (one executable layout for both): the ORAS file mapped to X's addresses,
/// offsets and data (.scratch/gen67/codex/xy-native60-report.md).
const XY_NATIVE60: &str = include_str!("../overrides-xy/native60.c");

/// Gen 7's native 60 fps (gfl2: the draw run again with the scene graph halfway, .scratch/gen67/gen7-60/report.md),
/// written for Ultra Sun; overrides-gen7/make-variants.py maps it to Ultra Moon's and to Sun and Moon's (shared)
/// addresses. Edit us/ only, then run the script.
const ULTRA_SUN_NATIVE60: &str = include_str!("../overrides-gen7/us/native60.c");
const ULTRA_MOON_NATIVE60: &str = include_str!("../overrides-gen7/um/native60.c");
const SUN_MOON_NATIVE60: &str = include_str!("../overrides-gen7/sm/native60.c");

/// Gen 7's Start-to-skip: Start in a cutscene asks the sequence player's own seek for 60 ticks before the
/// sequence's end (.scratch/gen67/codex/gen7-research-report.md). Off unless `GEN7_START_SKIP` is "1", which the
/// app's setting sets. Sun/Moon's file is mapped from the Ultra one (.scratch/gen67/codex/gen7/map-start-skip-variant.py).
const ULTRA_START_SKIP: &str = include_str!("../overrides-gen7-skip/start_skip.c");
const SUN_MOON_START_SKIP: &str = include_str!("../overrides-gen7-skip/start_skip_sm.c");

/// Omega Ruby's static code matches Alpha Sapphire's below about 0x3DEC21 only; from there four of
/// the hooked functions sit 8 bytes later (each checked by its whole body and its callers). 3dsrecomp
/// finds override addresses in the source text and accepts an address nobody calls without a word,
/// so Alpha Sapphire's would silently never run on Omega Ruby.
const OMEGA_RUBY_MOVED: [(&str, &str); 4] = [
    ("0x004CFE50", "0x004CFE58"), // the 3x4 matrix copy
    ("0x0049116C", "0x00491174"), // the camera aim
    ("0x0048D878", "0x0048D880"), // the camera push
    ("0x0054EA0C", "0x0054EA14"), // the animation evaluator
];

/// The remaster versions (the update's exheader) of the last update of each family, the builds the files
/// in overrides-update/ are made for. Each update relinks the game's code, so the cartridge files can't
/// be used with it.
const ORAS_UPDATE: u16 = 7; // 1.4
const XY_UPDATE: u16 = 5; // X 1.5, Y 1.5
const GEN7_UPDATE: u16 = 2; // Sun/Moon and Ultra Sun/Ultra Moon 1.2

/// The same overrides at the updates' own addresses, generated from the cartridge files above by each
/// folder's ports.py (address maps and proofs in its report.md). Edit the cartridge files, then rerun them.
const ALPHA_SAPPHIRE_UPDATE_NATIVE60: &str = include_str!("../overrides-update/oras7/as/native60.c");
const OMEGA_RUBY_UPDATE_NATIVE60: &str = include_str!("../overrides-update/oras7/or/native60.c");
const XY_UPDATE_NATIVE60: &str = include_str!("../overrides-update/xy/update5/native60.c");
const ULTRA_SUN_UPDATE_NATIVE60: &str = include_str!("../overrides-update/gen7/us/native60.c");
const ULTRA_MOON_UPDATE_NATIVE60: &str = include_str!("../overrides-update/gen7/um/native60.c");
const SUN_MOON_UPDATE_NATIVE60: &str = include_str!("../overrides-update/gen7/sm/native60.c");
const ULTRA_SUN_UPDATE_START_SKIP: &str = include_str!("../overrides-update/gen7/us/start_skip.c");
const ULTRA_MOON_UPDATE_START_SKIP: &str = include_str!("../overrides-update/gen7/um/start_skip.c");
const SUN_MOON_UPDATE_START_SKIP: &str = include_str!("../overrides-update/gen7/sm/start_skip.c");

/// The overrides for a title built from its update, whose exheader has the remaster version given. None
/// for an update they weren't made for: an override at another build's address replaces the wrong function.
pub fn update_overrides(program_id: u64, remaster: u16) -> Vec<(&'static str, String)> {
    let native60 = |text: &str| ("native60.c", text.to_owned());
    let start_skip = |text: &str| ("start_skip.c", text.to_owned());
    match (program_id, remaster) {
        (ALPHA_SAPPHIRE, ORAS_UPDATE) => vec![native60(ALPHA_SAPPHIRE_UPDATE_NATIVE60)],
        (OMEGA_RUBY, ORAS_UPDATE) => vec![native60(OMEGA_RUBY_UPDATE_NATIVE60)],
        (POKEMON_X | POKEMON_Y, XY_UPDATE) => vec![native60(XY_UPDATE_NATIVE60)],
        (ULTRA_SUN, GEN7_UPDATE) => vec![native60(ULTRA_SUN_UPDATE_NATIVE60), start_skip(ULTRA_SUN_UPDATE_START_SKIP)],
        (ULTRA_MOON, GEN7_UPDATE) => vec![native60(ULTRA_MOON_UPDATE_NATIVE60), start_skip(ULTRA_MOON_UPDATE_START_SKIP)],
        (SUN | MOON, GEN7_UPDATE) => vec![native60(SUN_MOON_UPDATE_NATIVE60), start_skip(SUN_MOON_UPDATE_START_SKIP)],
        _ => Vec::new(),
    }
}

/// The game-code overrides for a title, as (file name, C source). 3dsrecomp replaces functions by
/// address with no check of the title, so each game gets the file made at its own addresses and
/// every other title none.
pub fn overrides(program_id: u64) -> Vec<(&'static str, String)> {
    match program_id {
        ALPHA_SAPPHIRE => vec![("native60.c", ORAS_NATIVE60.to_owned())],
        OMEGA_RUBY => {
            let mut text = ORAS_NATIVE60.to_owned();
            for (sapphire, ruby) in OMEGA_RUBY_MOVED {
                assert!(text.contains(sapphire), "native60.c no longer uses {sapphire}: update OMEGA_RUBY_MOVED");
                text = text.replace(sapphire, ruby);
            }
            vec![("native60.c", text)]
        }
        POKEMON_X | POKEMON_Y => vec![("native60.c", XY_NATIVE60.to_owned())],
        ULTRA_SUN => vec![("native60.c", ULTRA_SUN_NATIVE60.to_owned()), ("start_skip.c", ULTRA_START_SKIP.to_owned())],
        ULTRA_MOON => vec![("native60.c", ULTRA_MOON_NATIVE60.to_owned()), ("start_skip.c", ULTRA_START_SKIP.to_owned())],
        SUN | MOON => vec![("native60.c", SUN_MOON_NATIVE60.to_owned()), ("start_skip.c", SUN_MOON_START_SKIP.to_owned())],
        _ => Vec::new(),
    }
}

/// The overrides' switches, read from the environment when the game starts: test flags, the part
/// of a tick the extra picture is at, and how many ticks to log (Gen 6), and Gen 7's flags and log.
pub const SWITCHES: [&str; 5] = ["ORAS_NATIVE60", "ORAS_NATIVE60_PART", "ORAS_NATIVE60_LOG", "GEN7_NATIVE60", "GEN7_NATIVE60_LOG"];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn each_gen6_game_gets_its_own_addresses() {
        let sapphire = &overrides(ALPHA_SAPPHIRE)[0].1;
        let ruby = &overrides(OMEGA_RUBY)[0].1;
        for (sapphire_at, ruby_at) in OMEGA_RUBY_MOVED {
            assert!(sapphire.contains(&format!("RECOMP_OVERRIDE({sapphire_at})")) || sapphire.contains(&format!("{sapphire_at}u")));
            assert!(!ruby.contains(sapphire_at) && ruby.contains(ruby_at));
        }
        assert_eq!(overrides(POKEMON_X), overrides(POKEMON_Y));
        assert_ne!(&overrides(POKEMON_X)[0].1, sapphire);
        assert_eq!(overrides(SUN), overrides(MOON));
        for gen7 in [ULTRA_SUN, ULTRA_MOON, SUN] {
            assert!(overrides(gen7)[0].1.contains("GEN7_NATIVE60"));
            assert!(overrides(gen7)[1].1.contains("GEN7_START_SKIP"));
        }
        assert_ne!(overrides(ULTRA_SUN), overrides(ULTRA_MOON));
        assert!(overrides(0x0004_0000_000A_0500).is_empty()); // Awakening
    }

    #[test]
    fn an_update_gets_its_own_addresses_and_another_update_none() {
        for game in [ALPHA_SAPPHIRE, OMEGA_RUBY, POKEMON_X, POKEMON_Y, SUN, MOON, ULTRA_SUN, ULTRA_MOON] {
            let cartridge = overrides(game);
            let remaster = match game {
                ALPHA_SAPPHIRE | OMEGA_RUBY => ORAS_UPDATE,
                POKEMON_X | POKEMON_Y => XY_UPDATE,
                _ => GEN7_UPDATE,
            };
            let updated = update_overrides(game, remaster);
            assert_eq!(updated.len(), cartridge.len(), "{game:016X}: the same files as the cartridge");
            for ((name, text), (cart_name, cart_text)) in updated.iter().zip(&cartridge) {
                assert_eq!(name, cart_name);
                assert_ne!(text, cart_text, "{game:016X} {name}: the update's addresses, not the cartridge's");
            }
            assert!(update_overrides(game, remaster + 1).is_empty(), "{game:016X}: an unknown update gets none");
        }
        assert_ne!(update_overrides(ALPHA_SAPPHIRE, ORAS_UPDATE), update_overrides(OMEGA_RUBY, ORAS_UPDATE));
        assert!(update_overrides(0x0004_0000_000E_DF00, 34).is_empty()); // Smash
    }
}
