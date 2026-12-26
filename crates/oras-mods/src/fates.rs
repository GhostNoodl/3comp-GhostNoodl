//! What Fire Emblem Fates: Special Edition (USA, CTR-P-BFZE) has on its touch screen, for the
//! one-screen layout (crate::one_screen): the touch screen floats in while the game shows
//! something on it worth reading or touching, and goes away again.
//!
//! The reading is Haiku's (github.com/tyle-beep/Haiku, vendor/zakuro/crates/zakuro/src/
//! bottom_scene.rs, MIT, Copyright (c) 2026 Haiku contributors), brought over to this crate's
//! peek32. The addresses are the cartridge's (its exheader's version 2; there is no update).
//!
//! Fates runs everything as a tree of "procs", each created with a name whose hash it keeps. A
//! proc is: +0x14 its first child, +0x1C its next sibling, +0x28 flags (bit 0: dying), +0x2C the
//! hash of its name. The scenes that use the touch screen are procs by name. On the map the touch
//! screen is ProcGameInfo: the byte at +0x30 is what it shows (1 a unit, 2 the other unit of a
//! pair or a target, 3 the map's overview), and the words at +0x1058 and +0x105C count what
//! suspends it. It keeps the last unit the cursor was on, so whether the cursor is on one now is
//! read from the map, as the game's own cursor does.

use crate::one_screen::{peek8, Reading};
use std::ops::Range;

/// the proc tree's roots, one per priority.
const PROC_ROOTS: u32 = 0x0075_2B48;
const ROOTS: u32 = 3;
const PROC_CHILD: u32 = 0x14;
const PROC_NEXT: u32 = 0x1C;
const PROC_FLAGS: u32 = 0x28;
const PROC_HASH: u32 = 0x2C;
/// the most procs walked, so a broken link can't go round forever.
const MOST_PROCS: usize = 4096;

/// where the game keeps the touch screen's proc on a map, the map, its cursor, its image (a byte a
/// tile, the index of the unit on it) and its units.
const GAME_INFO: u32 = 0x006D_526C;
const MAP: u32 = 0x006D_72F4;
const MAP_CURSOR: u32 = 0x006D_6EC4;
const MAP_IMAGE: u32 = 0x006D_73E8;
const UNIT_POOL: u32 = 0x006D_9F40;
const UNIT_BYTES: u32 = 0x140;

/// what a pointer of the game's can point at: its data and its heaps. A word that is none of
/// these is not followed (and one not mapped reads as 0).
const POINTERS: Range<u32> = 0x0010_0000..0x4000_0000;

/// a proc name's hash, as ProcInst::Create makes it.
const fn hash(name: &str) -> u32 {
    let bytes = name.as_bytes();
    let mut hash = 0u32;
    let mut at = 0;
    while at < bytes.len() {
        hash = hash.wrapping_mul(31).wrapping_add(bytes[at] as u32);
        at += 1;
    }
    if hash == 0 { 1 } else { hash }
}

/// a battle, animated or on the map, to its EXP bar and level-up.
const COMBAT: [u32; 7] = [
    hash("SequenceBattle"),
    hash("BattleSeq"),
    hash("ProcBattleInfo"),
    hash("ProcBattle"),
    hash("ExpSequence"),
    hash("GrowSequence"),
    hash("ProcGrowUp"),
];
const MOVIE: u32 = hash("ProcMovie");
const TALK_LOG: u32 = hash("TalkLogViewer");
const TUTORIAL: u32 = hash("ProcTutorialViewer");
const MESSAGE: u32 = hash("GameMessage");
/// a message's byte that is 1 when it is on the touch screen.
const MESSAGE_LOWER: u32 = 0x60;
const AVATAR: u32 = hash("ProcMyUnitEdit");
/// the avatar creator's menus on the top screen, with nothing on the touch screen.
const AVATAR_MENUS: [u32; 9] = [
    hash("LooksMenu"),
    hash("CategoryMenu"),
    hash("CharacterMenu"),
    hash("CharaMenu"),
    hash("GameDialogYesNo"),
    MESSAGE,
    hash("ProcTextChecker"),
    hash("ProcChange"),
    hash("FadeWait"),
];
const TARGET: u32 = hash("SequenceTargetSelect");
const UNIT_COMMAND: u32 = hash("UnitCommand");
const UNIT_LIST: u32 = hash("UnitListMapMenu");
const MAP_PLAYER: u32 = hash("MapSequenceHuman");
const CASTLE: u32 = hash("CastleSeq");
const TALK: u32 = hash("ProcTalkManager");

/// why the touch screen is worth bringing in.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub(crate) enum Reason {
    Combat = 1,
    /// the conversation log.
    Log,
    Tutorial,
    /// a message on the touch screen that waits for a key or a touch.
    Message,
    /// the avatar creator's choices.
    Avatar,
    /// choosing whom to attack, heal or trade with: the forecast.
    Target,
    UnitList,
    /// the map cursor is on a unit: its card.
    Unit,
    /// My Castle's map and tabs.
    Castle,
}

impl Reason {
    /// whether it is read at a glance, with nothing on it that has to be touched.
    fn glance(self) -> bool {
        matches!(self, Reason::Combat | Reason::Target | Reason::UnitList | Reason::Unit)
    }

    /// how long it has to last before the touch screen comes in, in reads (60 a second): the
    /// cursor passing over units, and menus that hand over to one another, don't flick it.
    fn settle(self) -> u32 {
        match self {
            Reason::Unit | Reason::Castle => 18,
            Reason::Avatar => 12,
            _ => 0,
        }
    }

    /// how long it stays once the reason has gone, in reads: the avatar creator takes its choices
    /// away for a second and a half between its steps.
    fn linger(self) -> u32 {
        match self {
            Reason::Avatar => 150,
            _ => 30,
        }
    }
}

fn pointer(peek32: &mut impl FnMut(u32) -> u32, at: u32) -> Option<u32> {
    Some(peek32(at)).filter(|word| POINTERS.contains(word) && word % 4 == 0)
}

/// the live procs: each one's address and its name's hash.
fn procs(peek32: &mut impl FnMut(u32) -> u32) -> Vec<(u32, u32)> {
    let mut found = Vec::new();
    let mut left: Vec<u32> = (0..ROOTS).filter_map(|root| pointer(peek32, PROC_ROOTS + root * 4)).collect();
    for _ in 0..MOST_PROCS {
        let Some(proc) = left.pop() else { break };
        left.extend(pointer(peek32, proc + PROC_NEXT));
        // a dying proc's children go with it
        if peek32(proc + PROC_FLAGS) & 1 == 0 {
            left.extend(pointer(peek32, proc + PROC_CHILD));
            found.push((proc, peek32(proc + PROC_HASH)));
        }
    }
    found
}

/// whether the map's touch screen shows the unit the cursor is on.
fn on_a_unit(peek32: &mut impl FnMut(u32) -> u32) -> Option<bool> {
    let info = pointer(peek32, GAME_INFO)?;
    let suspended = [0x1058, 0x105C].iter().any(|at| peek32(info + at) as i32 > 0);
    if suspended || !matches!(peek8(peek32, info + 0x30), 1 | 2) {
        return Some(false);
    }
    pointer(peek32, MAP)?;
    let cursor = pointer(peek32, MAP_CURSOR)?;
    let image = pointer(peek32, MAP_IMAGE)?;
    let [x, y] = [0x18, 0x1C].map(|at| f32::from_bits(peek32(cursor + at)));
    if !(0.0..32.0).contains(&x) || !(0.0..32.0).contains(&y) {
        return Some(false);
    }
    let index = peek8(peek32, image + 8 + (x as u32 | (y as u32) << 5));
    if index == 0 {
        return Some(false);
    }
    let unit = pointer(peek32, UNIT_POOL)? + (index as u32 - 1) * UNIT_BYTES;
    // bit 0: not on the map
    Some(peek32(unit + 8) & 1 == 0)
}

/// what the touch screen shows that is worth seeing, none for nothing; Err for a movie, which
/// sends it away at once.
fn reason(peek32: &mut impl FnMut(u32) -> u32) -> Result<Option<Reason>, ()> {
    let procs = procs(peek32);
    let has = |name: u32| procs.iter().any(|&(_, hash)| hash == name);
    let any = |names: &[u32]| names.iter().any(|&name| has(name));
    if has(MOVIE) {
        return Err(());
    }
    Ok(if any(&COMBAT) {
        Some(Reason::Combat)
    } else if has(TALK_LOG) {
        Some(Reason::Log)
    } else if has(TUTORIAL) {
        Some(Reason::Tutorial)
    } else if procs.iter().any(|&(proc, hash)| hash == MESSAGE && peek8(peek32, proc + MESSAGE_LOWER) == 1) {
        Some(Reason::Message)
    } else if has(AVATAR) && !any(&AVATAR_MENUS) {
        Some(Reason::Avatar)
    } else if has(TARGET) {
        Some(Reason::Target)
    } else if has(UNIT_COMMAND) {
        // the moved unit's card again, which would cover the command menu on the top screen
        None
    } else if has(UNIT_LIST) {
        Some(Reason::UnitList)
    } else if has(MAP_PLAYER) && on_a_unit(peek32).unwrap_or(false) {
        Some(Reason::Unit)
    } else if has(CASTLE) && !has(TALK) {
        Some(Reason::Castle)
    } else {
        None
    })
}

/// the game now, as the layout takes it. peek32 reads a guest word, 0 where nothing is mapped.
pub(crate) fn reading(peek32: &mut impl FnMut(u32) -> u32) -> Reading {
    match reason(peek32) {
        Err(()) => Reading { quiet: true, ..Reading::default() },
        Ok(None) => Reading::default(),
        Ok(Some(reason)) => Reading { touch: true, why: reason as u8, settle: reason.settle(), linger: reason.linger(), glance: reason.glance(), ..Reading::default() },
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::one_screen::{game, Director};
    use std::collections::HashMap;
    use zakuro_gpu::ScreenLayout;

    const FATES: u64 = 0x0004_0000_0017_9800;

    /// a game's memory with the given procs, siblings under one root.
    fn memory(names: &[&str]) -> HashMap<u32, u32> {
        let mut words = HashMap::new();
        let at = |index: usize| 0x0800_0000 + index as u32 * 0x100;
        if !names.is_empty() {
            words.insert(PROC_ROOTS + 4, at(0));
        }
        for (index, name) in names.iter().enumerate() {
            words.insert(at(index) + PROC_HASH, hash(name));
            if index + 1 < names.len() {
                words.insert(at(index) + PROC_NEXT, at(index + 1));
            }
        }
        words
    }

    fn of(words: &HashMap<u32, u32>) -> Result<Option<Reason>, ()> {
        reason(&mut |at| words.get(&at).copied().unwrap_or(0))
    }

    /// the player's map with the cursor on tile (3, 2), and a unit there.
    fn on_map() -> HashMap<u32, u32> {
        let mut words = memory(&["MapSequenceHuman"]);
        let (info, map, cursor, image, pool) = (0x0900_0000, 0x0900_2000, 0x0900_3000, 0x0900_4000, 0x0900_5000);
        words.extend([(GAME_INFO, info), (MAP, map), (MAP_CURSOR, cursor), (MAP_IMAGE, image), (UNIT_POOL, pool)]);
        words.insert(info + 0x30, 1);
        words.extend([(cursor + 0x18, 3f32.to_bits()), (cursor + 0x1C, 2f32.to_bits())]);
        // the tile's byte is at 8 + (3 | 2 << 5) = 0x4B: the last of its word. unit 5
        words.insert(image + 0x48, 5 << 24);
        words
    }

    #[test]
    fn a_name_hashes_as_the_game_hashes_it() {
        assert_eq!(hash("A"), 65);
        assert_eq!(hash("AB"), 65 * 31 + 66);
        assert_eq!(hash(""), 1);
    }

    #[test]
    fn each_scene_has_its_reason() {
        assert_eq!(of(&HashMap::new()), Ok(None));
        assert_eq!(of(&memory(&["ProcTalkManager"])), Ok(None));
        assert_eq!(of(&memory(&["Other", "SequenceTargetSelect"])), Ok(Some(Reason::Target)));
        // the fight comes before what led to it
        assert_eq!(of(&memory(&["SequenceTargetSelect", "ProcBattle"])), Ok(Some(Reason::Combat)));
        assert_eq!(of(&memory(&["ProcMyUnitEdit"])), Ok(Some(Reason::Avatar)));
        assert_eq!(of(&memory(&["ProcMyUnitEdit", "LooksMenu"])), Ok(None));
        assert_eq!(of(&memory(&["CastleSeq"])), Ok(Some(Reason::Castle)));
        assert_eq!(of(&memory(&["CastleSeq", "ProcTalkManager"])), Ok(None));
        assert_eq!(of(&memory(&["ProcMovie", "ProcBattle"])), Err(()));
        // a message counts on the touch screen alone
        let mut message = memory(&["GameMessage"]);
        assert_eq!(of(&message), Ok(None));
        message.insert(0x0800_0000 + MESSAGE_LOWER, 1);
        assert_eq!(of(&message), Ok(Some(Reason::Message)));
    }

    #[test]
    fn a_dying_proc_and_a_loop_are_passed_over() {
        let mut words = memory(&["ProcBattle"]);
        words.insert(0x0800_0000 + PROC_FLAGS, 1);
        assert_eq!(of(&words), Ok(None));
        words.insert(0x0800_0000 + PROC_NEXT, 0x0800_0000);
        assert_eq!(of(&words), Ok(None));
    }

    #[test]
    fn a_child_is_found() {
        let mut words = memory(&["Parent"]);
        words.insert(0x0800_0000 + PROC_CHILD, 0x0A00_0000);
        words.insert(0x0A00_0000 + PROC_HASH, hash("UnitListMapMenu"));
        assert_eq!(of(&words), Ok(Some(Reason::UnitList)));
    }

    #[test]
    fn the_cursor_on_a_unit_shows_its_card() {
        let mut words = on_map();
        assert_eq!(of(&words), Ok(Some(Reason::Unit)));
        // on an empty tile, or a unit not on the map
        words.insert(0x0900_3000 + 0x18, 4f32.to_bits());
        assert_eq!(of(&words), Ok(None));
        let mut words = on_map();
        words.insert(0x0900_5000 + 4 * UNIT_BYTES + 8, 1);
        assert_eq!(of(&words), Ok(None));
        // while the overview shows, or it is suspended
        let mut words = on_map();
        words.insert(0x0900_0000 + 0x30, 3);
        assert_eq!(of(&words), Ok(None));
        let mut words = on_map();
        words.insert(0x0900_0000 + 0x1058, 1);
        assert_eq!(of(&words), Ok(None));
    }

    #[test]
    fn the_layout_follows_fates() {
        let fates = game(FATES, None).expect("Fates is followed");
        let (map, unit, fight, movie) = (memory(&["MapSequenceHuman"]), on_map(), memory(&["ProcBattle"]), memory(&["ProcMovie"]));
        let mut director = Director::default();
        let run = |director: &mut Director, words: &HashMap<u32, u32>, reads: u32| {
            let mut layout = None;
            for _ in 0..reads {
                layout = Some(director.shows(fates.reading(|at| words.get(&at).copied().unwrap_or(0)), false).layout);
            }
            layout.unwrap() == ScreenLayout::OneScreenCorner
        };
        assert!(!run(&mut director, &map, 5));
        // the cursor passing over a unit doesn't bring it in, resting on one does
        assert!(!run(&mut director, &unit, 10));
        assert!(!run(&mut director, &map, 1));
        assert!(!run(&mut director, &unit, 17));
        assert!(run(&mut director, &unit, 1));
        // it stays a moment, then goes
        assert!(run(&mut director, &map, 29));
        assert!(!run(&mut director, &map, 1));
        // a fight brings it at once, a movie sends it away at once
        assert!(run(&mut director, &fight, 1));
        assert!(!run(&mut director, &movie, 1));
        // sent away over a unit, it comes back for the fight
        assert!(run(&mut director, &unit, 18));
        assert!(director.dismiss());
        assert!(!run(&mut director, &unit, 60));
        assert!(run(&mut director, &fight, 1));
    }

    #[test]
    fn what_is_touched_comes_to_the_middle() {
        let fates = game(FATES, None).unwrap();
        let castle = memory(&["CastleSeq"]);
        let mut director = Director::default();
        let shown = (0..18).map(|_| director.shows(fates.reading(|at| castle.get(&at).copied().unwrap_or(0)), false)).last().unwrap();
        assert_eq!(shown.layout, ScreenLayout::OneScreen { bottom: true });
    }
}
