//! Which game a dump is, for EmblemDS's setup (setup.rs): apart from the setup itself so the
//! host's tests can check it.

/// The games setup accepts. EmblemGames.java lists the ones 3comp knows with what the picker shows; any other game is
/// set up as it is (Plain), after the setup screen warned that it may not run.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Game {
    /// Fire Emblem Awakening, USA or EUR: the only one with EmblemDS's own mods (each release's
    /// overrides at its own addresses, exalt_mods::overrides).
    Awakening,
    /// Fire Emblem Echoes: Shadows of Valentia, USA (CTR-P-AJJE).
    Echoes,
    /// Fire Emblem Fates Special Edition, USA: all three paths on one card. Its title ID
    /// (exalt_mods::FATES_SPECIAL_USA) and product code (CTR-P-BFZE) must both match: EmblemGames.java
    /// knows it by the title ID, so a dump with the code but another ID would set up a title it has
    /// no entry for.
    FatesSpecial,
    /// Pokémon Omega Ruby or Alpha Sapphire, USA.
    Oras,
    /// Pokémon X, Y, Sun, Moon, Ultra Sun or Ultra Moon, USA, at revision 0.
    Pokemon,
    /// The game as it is, no mods of its own: one EmblemGames.java lists without any (a ROM hack with a
    /// title of its own included), or a game 3comp doesn't know.
    Plain,
}

/// The high half of a game's title ID (an update, DLC, demo or system title has another).
const GAME_HIGH: u64 = 0x0004_0000;
const FATES_SPECIAL_CODE: &str = "CTR-P-BFZE";
/// Native 60 fps replaces functions at addresses in the revision 3 base game.
const ORAS_REMASTER: u16 = 3;
/// Pokémon X and Y (Gen 6, the ORAS engine) and Sun, Moon, Ultra Sun and Ultra Moon (Gen 7), USA.
const POKEMON_TITLES: [u64; 6] =
    [0x0004_0000_0005_5D00, 0x0004_0000_0005_5E00, 0x0004_0000_0016_4800, 0x0004_0000_0017_5E00, 0x0004_0000_001B_5000, 0x0004_0000_001B_5100];
/// Their enhancements are made at the cartridge release's addresses (enhancements.txt, rev0).
const POKEMON_REMASTER: u16 = 0;

impl Game {
    #[cfg_attr(not(target_os = "android"), allow(dead_code))] // called by setup.rs, on Android only
    pub(crate) fn of(title: &zakuro_fs::Title) -> Result<Game, String> {
        Self::identify(title.program_id(), title.ncch.product_code.trim_end_matches('\0'), title.exheader.remaster_version)
    }

    fn identify(program_id: u64, product_code: &str, remaster: u16) -> Result<Game, String> {
        match program_id {
            exalt_mods::USA | exalt_mods::EUR => return Ok(Game::Awakening),
            exalt_mods::ECHOES_USA => return Ok(Game::Echoes),
            id if oras_mods::TITLES.contains(&id) => {
                if remaster != ORAS_REMASTER {
                    return Err(format!(
                        "This is revision {remaster} of the game. 3comp needs the US release at revision {ORAS_REMASTER}, without an update CIA."
                    ));
                }
                return Ok(Game::Oras);
            }
            id if POKEMON_TITLES.contains(&id) => {
                if remaster != POKEMON_REMASTER {
                    return Err(format!(
                        "This is revision {remaster} of the game. 3comp needs the US cartridge release, revision {POKEMON_REMASTER}, without an update CIA."
                    ));
                }
                return Ok(Game::Pokemon);
            }
            _ => {}
        }
        let fates_id = program_id == exalt_mods::FATES_SPECIAL_USA;
        let fates_code = product_code == FATES_SPECIAL_CODE;
        match (fates_id, fates_code) {
            (true, true) => Ok(Game::FatesSpecial),
            (true, false) | (false, true) => Err(format!(
                "This file is not a Fire Emblem Fates Special Edition (US) 3comp can set up: its title ID is {program_id:016X} and its product code {product_code}; Special Edition has {:016X} and {FATES_SPECIAL_CODE}.",
                exalt_mods::FATES_SPECIAL_USA
            )),
            (false, false) if program_id >> 32 == GAME_HIGH => Ok(Game::Plain),
            (false, false) => Err(format!(
                "This file is not a game ({program_id:016X}, {product_code}): 3comp sets up 3DS games, not updates, DLC, demos or system titles."
            )),
        }
    }

    /// Whether EmblemDS's Awakening layers (feet, Naga's Tear) apply; its overrides come from
    /// exalt_mods::overrides by title.
    #[cfg_attr(not(target_os = "android"), allow(dead_code))] // called by setup.rs, on Android only
    pub(crate) fn has_awakening_mods(self) -> bool { self == Game::Awakening }
}

/// The high half of every update's title ID; the low half is its game's.
const UPDATE_HIGH: u64 = 0x0004_000E_0000_0000;

/// Whether update_id is the update of the game program_id: the update's high half and the game's low half.
#[cfg_attr(not(target_os = "android"), allow(dead_code))] // called by setup.rs, on Android only
pub(crate) fn check_update(program_id: u64, update_id: u64) -> Result<(), String> {
    let expected = UPDATE_HIGH | (program_id & 0xFFFF_FFFF);
    if update_id != expected {
        return Err(format!("This file is not this game's update: its title ID is {update_id:016X}, and the update of {program_id:016X} has {expected:016X}."));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fates_special_needs_its_title_id_and_product_code() {
        assert_eq!(Game::identify(exalt_mods::FATES_SPECIAL_USA, FATES_SPECIAL_CODE, 0), Ok(Game::FatesSpecial));
        // the product code alone (another title ID) and the title ID alone are both refused, naming what was found
        let code_only = Game::identify(0x0004_0000_0017_9A00, FATES_SPECIAL_CODE, 0).unwrap_err();
        assert!(code_only.contains("0004000000179A00") && code_only.contains(FATES_SPECIAL_CODE), "{code_only}");
        let id_only = Game::identify(exalt_mods::FATES_SPECIAL_USA, "CTR-P-BFYE", 0).unwrap_err();
        assert!(id_only.contains("0004000000179800") && id_only.contains("CTR-P-BFYE"), "{id_only}");
    }

    #[test]
    fn awakening_and_echoes_are_known_by_title_id() {
        assert_eq!(Game::identify(exalt_mods::USA, "CTR-P-AFEE", 0), Ok(Game::Awakening));
        assert_eq!(Game::identify(exalt_mods::ECHOES_USA, "CTR-P-AJJE", 0), Ok(Game::Echoes));
        assert_eq!(Game::identify(exalt_mods::EUR, "CTR-P-AFEP", 0), Ok(Game::Awakening));
    }

    #[test]
    fn a_game_3comp_does_not_know_is_set_up_as_it_is() {
        // Ocarina of Time 3D, and Fates: Conquest at any revision
        assert_eq!(Game::identify(0x0004_0000_0003_3500, "CTR-P-AQEE", 0), Ok(Game::Plain));
        assert_eq!(Game::identify(exalt_mods::FATES_CONQUEST_USA, "CTR-P-BFYE", 1), Ok(Game::Plain));
        // an update, DLC, a demo and a system title are not games
        for id in [0x0004_000E_0003_3500, 0x0004_008C_0003_3500, 0x0004_0002_0003_3500, 0x0004_0010_0002_1000] {
            assert!(Game::identify(id, "", 0).unwrap_err().contains("not a game"));
        }
    }

    #[test]
    fn xy_legacy_is_a_game_of_its_own_at_any_revision() {
        // the patcher's builds keep X's and Y's product codes and say revision 5
        for id in [0x0004_0000_0E4C_3100, 0x0004_0000_0E4C_3200] {
            assert_eq!(Game::identify(id, "CTR-P-EKJA", 5), Ok(Game::Plain));
            assert_eq!(Game::identify(id, "CTR-P-EK2A", 0), Ok(Game::Plain));
        }
    }

    #[test]
    fn oras_requires_the_supported_title_and_revision() {
        for (id, code) in [(0x0004_0000_0011_C400, "CTR-P-ECRA"), (0x0004_0000_0011_C500, "CTR-P-ECLA")] {
            assert_eq!(Game::identify(id, code, 3), Ok(Game::Oras));
            let wrong_revision = Game::identify(id, code, 2).unwrap_err();
            assert!(wrong_revision.contains("revision 2") && wrong_revision.contains("revision 3"), "{wrong_revision}");
            assert!(Game::identify(id | 0x0000_000E_0000_0000, code, 3).is_err());
        }
    }

    #[test]
    fn gen6_and_gen7_pokemon_require_the_cartridge_revision() {
        // the product codes the USA dumps carry
        let games = [(0x0004_0000_0005_5D00, "CTR-P-EKJA"), (0x0004_0000_0005_5E00, "CTR-P-EK2A"), (0x0004_0000_0016_4800, "CTR-P-BNDA"),
            (0x0004_0000_0017_5E00, "CTR-P-BNEA"), (0x0004_0000_001B_5000, "CTR-P-A2AA"), (0x0004_0000_001B_5100, "CTR-P-A2BA")];
        for (id, code) in games {
            assert_eq!(Game::identify(id, code, 0), Ok(Game::Pokemon));
            let wrong_revision = Game::identify(id, code, 1).unwrap_err();
            assert!(wrong_revision.contains("revision 1") && wrong_revision.contains("revision 0"), "{wrong_revision}");
            // an update's title ID is not a game
            assert!(Game::identify(id | 0x0000_000E_0000_0000, code, 0).is_err());
        }
    }

    #[test]
    fn an_update_must_be_the_games_own() {
        let alpha_sapphire = 0x0004_0000_0011_C500;
        assert_eq!(check_update(alpha_sapphire, 0x0004_000E_0011_C500), Ok(()));
        // Omega Ruby's update, the game itself, and the game's DLC are refused, naming both IDs
        for wrong in [0x0004_000E_0011_C400, alpha_sapphire, 0x0004_008C_0011_C500] {
            let error = check_update(alpha_sapphire, wrong).unwrap_err();
            assert!(error.contains(&format!("{wrong:016X}")) && error.contains("0004000E0011C500"), "{error}");
        }
    }
}
