//! Pictures of the game left undrawn while fast forward outruns the host GPU.

/// Leaves whole pictures of the game undrawn. A picture is what the game asks for between two display transfers to
/// the top screen: a place in its own run of commands, so each buffer's clear, draws and transfer fall on one side
/// of it. (The swap of the top screen comes with the display's refresh, which can fall between a buffer's draws; it
/// ends the picture only for a game that shows the top screen without such a transfer.) A buffer that missed a draw is not copied to a screen either, so a screen keeps the last picture that
/// was drawn in full and never shows a cleared or half-drawn one. The game swaps a screen to the buffer it meant that
/// picture for all the same; that buffer still holds an older picture, so the swap is not made (holds_no_picture). Its buffers are not cleared (Gpu::memory_fill).
#[derive(Default)]
pub(crate) struct FrameSkip {
    /// pictures left undrawn after each one drawn
    skipped_per_drawn: u32,
    /// pictures left undrawn since the last one drawn
    run: u32,
    /// the picture being made now is left undrawn
    skipping: bool,
    /// the colour buffers that missed a draw since their last display transfer
    undrawn: Vec<u32>,
    /// a display transfer to the top screen ended a picture since the top screen's last swap
    transfer_ended_picture: bool,
    /// where the display transfers left out were to go: buffers still holding an older picture
    unfilled: Vec<u32>,
    /// pictures drawn since the last one left out
    drawn_in_a_row: u32,
}

impl FrameSkip {
    /// pictures drawn in a row after which no buffer counts as missing its picture any more
    const UNFILLED_PICTURES: u32 = 8;

    /// How many pictures go undrawn after each one drawn, from the next picture on; 0 draws them all.
    pub(crate) fn set(&mut self, skipped_per_drawn: u32) {
        self.skipped_per_drawn = skipped_per_drawn;
    }

    fn next_picture(&mut self) {
        self.skipping = self.run < self.skipped_per_drawn;
        self.run = if self.skipping { self.run + 1 } else { 0 };
        // pictures are all drawn again: no swap stays held back for a buffer the game no longer fills by a
        // transfer. Not at once, the swap of the last picture left out comes with a later refresh
        self.drawn_in_a_row = if self.skipping { 0 } else { self.drawn_in_a_row + 1 };
        if self.drawn_in_a_row == Self::UNFILLED_PICTURES {
            self.unfilled.clear();
        }
    }

    /// The top screen was swapped: the next picture begins, unless the game's transfers to that screen say where.
    pub(crate) fn top_swapped(&mut self) {
        if !std::mem::take(&mut self.transfer_ended_picture) {
            self.next_picture();
        }
    }

    pub(crate) fn skipping(&self) -> bool {
        self.skipping
    }

    /// Whether a draw into the colour buffer at `target` is left out.
    pub(crate) fn skips_draw(&mut self, target: u32) -> bool {
        if self.skipping && !self.undrawn.contains(&target) {
            self.undrawn.push(target);
        }
        self.skipping
    }

    /// Whether a display transfer from `source` is left out: the buffer missed a draw, so what it holds is not a
    /// picture, and `output` keeps the picture it had. The transfer ends that buffer's picture either way, and one
    /// to the top screen (`top`) ends the game's picture.
    pub(crate) fn skips_transfer(&mut self, source: u32, output: u32, top: bool) -> bool {
        let before = self.undrawn.len();
        self.undrawn.retain(|undrawn| *undrawn != source);
        let skipped = self.undrawn.len() != before;
        self.unfilled.retain(|unfilled| *unfilled != output);
        if skipped {
            self.unfilled.push(output);
        }
        if top {
            self.transfer_ended_picture = true;
            self.next_picture();
        }
        skipped
    }

    /// Whether the buffer a screen is being swapped to missed its picture: the transfer into it was left out.
    pub(crate) fn holds_no_picture(&self, buffer: u32) -> bool {
        self.unfilled.contains(&buffer)
    }
}

#[cfg(test)]
mod tests {
    use super::FrameSkip;
    /// the buffers drawn into, and the two each screen is shown from in turn
    const TOP: u32 = 0x1800_0000;
    const BOTTOM: u32 = 0x1810_0000;
    const TOP_SHOWN: [u32; 2] = [0x1820_0000, 0x1830_0000];
    const BOTTOM_SHOWN: [u32; 2] = [0x1840_0000, 0x1850_0000];

    /// The two screens as the game and the display see them.
    #[derive(Default)]
    struct Screens {
        /// the picture each shown buffer holds (top's two, bottom's two), and the buffer each screen is on
        holds: [[u32; 2]; 2],
        on: [usize; 2],
        /// the buffers the game asked both screens to be swapped to, at the display's next refresh
        asked: Option<usize>,
        /// the pictures the top and bottom screens showed after each refresh
        seen: Vec<[u32; 2]>,
    }

    /// Picture `number` as Pokemon X and Y make it: the bottom screen's buffer, then the top's, whose transfer ends
    /// it, into each screen's buffers in turn, and then asks for the swap. The swap comes with the display's
    /// refresh, which falls after `swap_after` of the next picture's four steps.
    fn picture(skip: &mut FrameSkip, screens: &mut Screens, number: u32, swap_after: usize) {
        let back = number as usize % 2;
        let mut drawn = [false; 2];
        for step in 0..4 {
            match step {
                0 => drawn[1] = !skip.skips_draw(BOTTOM),
                1 => {
                    let copied = !skip.skips_transfer(BOTTOM, BOTTOM_SHOWN[back], false);
                    assert_eq!(copied, drawn[1], "the bottom is copied exactly when drawn");
                    if copied {
                        screens.holds[1][back] = number;
                    }
                }
                2 => drawn[0] = !skip.skips_draw(TOP),
                _ => {
                    let copied = !skip.skips_transfer(TOP, TOP_SHOWN[back], true);
                    assert_eq!(copied, drawn[0], "the top is copied exactly when drawn");
                    if copied {
                        screens.holds[0][back] = number;
                    }
                }
            }
            if step == swap_after {
                if let Some(asked) = screens.asked.take() {
                    skip.top_swapped();
                    for (screen, shown) in [TOP_SHOWN, BOTTOM_SHOWN].into_iter().enumerate() {
                        if !skip.holds_no_picture(shown[asked]) {
                            screens.on[screen] = asked;
                        }
                    }
                    screens.seen.push([screens.holds[0][screens.on[0]], screens.holds[1][screens.on[1]]]);
                }
            }
        }
        assert_eq!(drawn[0], drawn[1], "a picture is drawn whole or not at all");
        screens.asked = Some(back);
    }

    #[test]
    fn draws_one_picture_then_leaves_out_as_many_as_set_and_screens_never_go_back() {
        for swap_after in 0..4 {
            let (mut skip, mut screens) = (FrameSkip::default(), Screens::default());
            for number in 1..=14 {
                // two left out for each one drawn from picture 3 on (the one under way when it is set is drawn),
                // all drawn again from 10 on
                match number {
                    3 => skip.set(2),
                    10 => skip.set(0),
                    _ => {}
                }
                picture(&mut skip, &mut screens, number, swap_after);
            }
            // each screen shows only pictures that were drawn, never an older one than before, and all of them
            // once none is left out. (A held swap leaves a screen on a buffer the game then draws the next
            // picture into, so one screen can show it a refresh before the other.)
            const DRAWN: [u32; 8] = [1, 2, 3, 6, 9, 11, 12, 13];
            for screen in 0..2 {
                let seen: Vec<u32> = screens.seen.iter().map(|seen| seen[screen]).collect();
                assert!(seen.iter().all(|shown| DRAWN.contains(shown)), "swap after step {swap_after}: {seen:?}");
                assert!(seen.is_sorted(), "swap after step {swap_after}: {seen:?}");
                assert_eq!(seen[seen.len() - 3..], [11, 12, 13], "swap after step {swap_after}");
            }
        }
    }

    #[test]
    fn the_swap_ends_the_picture_of_a_game_with_no_transfer_to_the_top_screen() {
        let mut skip = FrameSkip::default();
        skip.set(1);
        let mut drawn = Vec::new();
        for _ in 0..4 {
            drawn.push(!skip.skips_draw(TOP));
            // a transfer to somewhere else, not from the buffer drawn into
            assert!(!skip.skips_transfer(BOTTOM, BOTTOM_SHOWN[0], false));
            skip.top_swapped();
        }
        assert_eq!(drawn, [true, false, true, false]);
    }

    #[test]
    fn a_buffer_that_missed_a_draw_is_not_shown_even_if_drawn_into_later() {
        let mut skip = FrameSkip::default();
        skip.set(1);
        skip.top_swapped();
        assert!(skip.skipping() && skip.skips_draw(TOP));
        skip.top_swapped();
        assert!(!skip.skips_draw(TOP));
        assert!(skip.skips_transfer(TOP, TOP_SHOWN[0], false) && skip.holds_no_picture(TOP_SHOWN[0]));
        // once drawn whole it is shown
        assert!(!skip.skips_draw(TOP) && !skip.skips_transfer(TOP, TOP_SHOWN[0], false) && !skip.holds_no_picture(TOP_SHOWN[0]));
    }
}
