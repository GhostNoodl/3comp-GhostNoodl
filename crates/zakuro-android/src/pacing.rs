use std::time::{Duration, Instant};

/// Guest cycles measure game-clock progress even when presentation skips or repeats pictures.
pub(crate) fn emulation_rates(cycles: u64, elapsed: Duration) -> (f64, f64) {
    if elapsed.is_zero() { return (0.0, 0.0); }
    let cycles_per_second = cycles as f64 / elapsed.as_secs_f64();
    (cycles_per_second / zakuro_core::CYCLES_PER_FRAME as f64, cycles_per_second / 268_111_856.0 * 100.0)
}

/// Keep alternating heavy/cheap guest ticks on the same timeline, with at most one step of debt.
pub(crate) fn next_deadline(deadline: Instant, now: Instant, step: Duration) -> Instant {
    (deadline + step).max(now.checked_sub(step).unwrap_or(now))
}

/// frames between looks at how fast vsync pacing runs, 2 s on a 60 Hz panel.
pub(crate) const PACE_WINDOW: u32 = 120;

/// whether frames paced by vsync came faster than a 60 Hz panel can show them.
pub(crate) fn outruns_60(frames: u32, elapsed: Duration) -> bool {
    frames as f64 > 60.5 * elapsed.as_secs_f64()
}

/// whether frame generation's two presents per frame run into a panel held at 60 Hz: the loop then
/// runs at half speed, game included, with nothing else wrong. a GPU that can't keep up lands elsewhere.
pub(crate) fn held_at_60(frames: u32, elapsed: Duration) -> bool {
    let fps = frames as f64 / elapsed.as_secs_f64();
    (29.0..31.0).contains(&fps)
}

/// what a present that would only repeat the last picture does.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Repeats {
    Show,
    /// left out while the GPU has not finished the last present. A repeat queued behind a
    /// picture the GPU is still drawing only fills the swapchain: the present call then blocks
    /// the emulation thread, the GPU idles between frames and its clock drops (B05).
    SkipWhileBehind,
    Skip,
}

impl Repeats {
    /// from debug.zakuro.present: 1 always leave repeats out, 4 always show them; frame
    /// generation presents every tick.
    pub(crate) fn chosen(switches: u32, generating: bool) -> Self {
        if generating || switches & 4 != 0 {
            Repeats::Show
        } else if switches & 1 != 0 {
            Repeats::Skip
        } else {
            Repeats::SkipWhileBehind
        }
    }
}

/// Lets frame interpolation give way, so the game keeps its speed rather than its smoothness. It rests when a
/// refresh's work runs past `budget` percent of the refresh: the next `rest` refreshes go without a picture in
/// between (0 never rests). It also rests when the game falls behind, the loop's average time (emulation and
/// present, about the last 32 refreshes) past `late` percent of a refresh (0 never): a GPU or present that can't
/// keep up shows only there, while the odd late refresh the display queue absorbs doesn't count. That rest doubles
/// each time lateness comes back within two seconds of the last rest, up to 64 times, so a scene the GPU can't draw
/// twice stays without instead of swinging between the two.
pub(crate) struct TwinRest {
    frame_time: Duration,
    rest: u32,
    budget: u32,
    late: u32,
    /// refreshes left without pictures in between
    left: u32,
    /// the length of the last rest for lateness
    late_len: u32,
    /// refreshes since the last rest ended
    since_rest: u32,
    average_frame: Duration,
    /// refreshes rested and rests lateness began, since the last take_counts
    rested: u32,
    late_rests: u32,
}

/// How many of the game's pictures go undrawn for each one drawn while fast forward runs (Gpu::set_frame_skip):
/// one more whenever the loop can't keep the speed asked for, one fewer once it has had time to spare for a while.
/// The panel shows 60 pictures a second at most, so at 2x or 3x the first ones left out were never going to be seen.
#[derive(Default)]
pub(crate) struct FastForwardSkip {
    skip: u32,
    /// the loops and their emulation time in the window being measured
    loops: u32,
    work: Duration,
    /// windows with time to spare in a row
    spare: u32,
}

impl FastForwardSkip {
    /// loops in a window: half a second at normal speed
    const WINDOW: u32 = 30;
    /// a window has time to spare when its work took under this share of its time
    const SPARE_SHARE: f32 = 0.6;
    /// windows with time to spare before one more picture is drawn again, so a scene on the edge doesn't swing
    const SPARE_WINDOWS: u32 = 8;

    /// Takes one loop's emulation time and the time a loop has at the fast-forward `level`, and gives the pictures
    /// to leave undrawn per one drawn. None at level 1, and at most `2 * level - 1`: at 3x a 60 fps game still
    /// shows 30 pictures a second.
    pub(crate) fn refresh(&mut self, level: i32, work: Duration, interval: Duration) -> u32 {
        if level <= 1 {
            *self = Self::default();
            return 0;
        }
        let most = 2 * level as u32 - 1;
        self.loops += 1;
        self.work += work;
        if self.loops == Self::WINDOW {
            let time = interval * Self::WINDOW;
            if self.work > time {
                self.skip += 1;
                self.spare = 0;
            } else if self.work < time.mul_f32(Self::SPARE_SHARE) {
                self.spare += 1;
                if self.spare == Self::SPARE_WINDOWS {
                    self.skip = self.skip.saturating_sub(1);
                    self.spare = 0;
                }
            } else {
                self.spare = 0;
            }
            (self.loops, self.work) = (0, Duration::ZERO);
        }
        self.skip = self.skip.min(most);
        self.skip
    }
}

impl TwinRest {
    pub(crate) fn new(frame_time: Duration, rest: u32, budget: u32, late: u32) -> Self {
        TwinRest { frame_time, rest, budget, late, left: 0, late_len: 0, since_rest: u32::MAX, average_frame: frame_time, rested: 0, late_rests: 0 }
    }

    /// Takes one refresh's emulation time and the last loop's whole time, and says whether the next picture may
    /// have one in between.
    pub(crate) fn refresh(&mut self, work: Duration, last_frame: Duration) -> bool {
        let over = work > self.frame_time.mul_f32(self.budget as f32 / 100.0);
        // a pause or a load counts as one refresh behind, not seconds of it
        self.average_frame = (self.average_frame * 31 + last_frame.min(self.frame_time * 2)) / 32;
        let late = self.late > 0 && self.average_frame > self.frame_time.mul_f32(self.late as f32 / 100.0);
        if self.rest > 0 && late {
            if self.left == 0 {
                self.late_len = if self.since_rest < 120 {
                    self.late_len.saturating_mul(2).clamp(self.rest, self.rest.saturating_mul(64))
                } else {
                    self.rest
                };
                self.late_rests += 1;
            }
            // measured afresh after the rest
            self.average_frame = self.frame_time;
            self.left = self.left.max(self.late_len);
        } else if self.rest > 0 && over {
            self.left = self.left.max(self.rest);
        } else {
            self.left = self.left.saturating_sub(1);
        }
        self.since_rest = if self.left > 0 { 0 } else { self.since_rest.saturating_add(1) };
        self.rested += u32::from(self.left > 0);
        self.left == 0
    }

    /// (refreshes rested, rests lateness began, the last such rest's length), the counts starting over.
    pub(crate) fn take_counts(&mut self) -> (u32, u32, u32) {
        (std::mem::take(&mut self.rested), std::mem::take(&mut self.late_rests), self.late_len)
    }
}

/// p50, p95 and p99 of a benchmark window's samples (nearest rank), zeros when there are none.
pub(crate) fn percentiles(samples: &mut [f32]) -> [f32; 3] {
    if samples.is_empty() {
        return [0.0; 3];
    }
    samples.sort_by(f32::total_cmp);
    let at = |p: f32| samples[((p * samples.len() as f32).ceil() as usize).clamp(1, samples.len()) - 1];
    [at(0.50), at(0.95), at(0.99)]
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn fast_forward_skips_more_while_late_and_less_after_time_to_spare() {
        let interval = Duration::from_micros(8_333);
        let mut skip = FastForwardSkip::default();
        let window = |skip: &mut FastForwardSkip, level, work_us| (0..FastForwardSkip::WINDOW).map(|_| skip.refresh(level, Duration::from_micros(work_us), interval)).last().unwrap();
        // keeping up: nothing is left out
        assert_eq!(window(&mut skip, 2, 7_000), 0);
        // late: one more for each window, up to 2 * level - 1
        assert_eq!([window(&mut skip, 2, 16_700), window(&mut skip, 2, 12_000), window(&mut skip, 2, 9_000), window(&mut skip, 2, 9_000)], [1, 2, 3, 3]);
        // on time without much to spare: it stays
        assert_eq!(window(&mut skip, 2, 6_000), 3);
        // time to spare for a while: one fewer, and the count starts again
        for _ in 1..FastForwardSkip::SPARE_WINDOWS {
            assert_eq!(window(&mut skip, 2, 3_000), 3);
        }
        assert_eq!(window(&mut skip, 2, 3_000), 2);
        assert_eq!(window(&mut skip, 2, 3_000), 2);
        // fast forward off: all pictures are drawn, and nothing is remembered
        assert_eq!(skip.refresh(1, Duration::from_micros(16_700), interval * 2), 0);
        assert_eq!(window(&mut skip, 3, 7_000), 0);
    }

    #[test]
    fn repeats_are_left_out_only_while_the_gpu_is_behind_by_default() {
        assert_eq!(Repeats::chosen(0, false), Repeats::SkipWhileBehind);
        assert_eq!(Repeats::chosen(1, false), Repeats::Skip);
        assert_eq!(Repeats::chosen(4, false), Repeats::Show);
        assert_eq!(Repeats::chosen(5, false), Repeats::Show);
        // frame generation needs a present every tick
        assert_eq!(Repeats::chosen(0, true), Repeats::Show);
        assert_eq!(Repeats::chosen(1, true), Repeats::Show);
    }

    #[test]
    fn two_presents_a_frame_on_a_60_hz_panel_count_as_held() {
        let window = |fps: f64| Duration::from_secs_f64(PACE_WINDOW as f64 / fps);
        assert!(held_at_60(PACE_WINDOW, window(30.0)));
        assert!(!held_at_60(PACE_WINDOW, window(60.0)));
        assert!(!held_at_60(PACE_WINDOW, window(48.0)));
    }

    #[test]
    fn only_a_panel_faster_than_60_counts_as_outrunning_it() {
        let window = |fps: f64| Duration::from_secs_f64(PACE_WINDOW as f64 / fps);
        assert!(outruns_60(PACE_WINDOW, window(61.0)));
        assert!(!outruns_60(PACE_WINDOW, window(60.04)));
        assert!(!outruns_60(PACE_WINDOW, window(30.0)));
    }

    #[test]
    fn speed_comes_from_guest_time_not_present_count() {
        assert_eq!(emulation_rates(0, Duration::ZERO), (0.0, 0.0));
        for speed in [1, 3, 4] {
            let (fps, percent) = emulation_rates(268_111_856 * speed, Duration::from_secs(1));
            assert!((percent - speed as f64 * 100.0).abs() < 0.0001);
            assert!((fps - 268_111_856.0 / zakuro_core::CYCLES_PER_FRAME as f64 * speed as f64).abs() < 0.0001);
        }
    }

    #[test]
    fn alternating_heavy_and_cheap_ticks_keep_the_timeline() {
        let start = Instant::now();
        let step = Duration::from_millis(16);
        let after_heavy = next_deadline(start, start + Duration::from_millis(20), step);
        assert_eq!(after_heavy, start + step);
        let after_cheap = next_deadline(after_heavy, start + Duration::from_millis(21), step);
        assert_eq!(after_cheap, start + step * 2);
    }

    #[test]
    fn long_pause_keeps_at_most_one_step_of_debt() {
        let start = Instant::now();
        let step = Duration::from_millis(16);
        let now = start + Duration::from_secs(10);
        assert_eq!(next_deadline(start, now, step), now - step);
    }

    #[test]
    fn light_non_fifo_frames_keep_the_configured_interval() {
        let start = Instant::now();
        let step = Duration::from_millis(20);
        let first = next_deadline(start, start + Duration::from_millis(2), step);
        let second = next_deadline(first, first + Duration::from_millis(2), step);
        assert_eq!(first, start + step);
        assert_eq!(second, start + step * 2);
    }

    const FRAME: Duration = Duration::from_millis(16);
    const QUICK: Duration = Duration::from_millis(8);
    const SLOW: Duration = Duration::from_millis(32);

    #[test]
    fn work_over_budget_rests_for_the_rest_length() {
        let mut twins = TwinRest::new(FRAME, 4, 95, 0);
        assert!(twins.refresh(QUICK, QUICK));
        assert!(!twins.refresh(SLOW, QUICK));
        let allowed: Vec<bool> = (0..4).map(|_| twins.refresh(QUICK, QUICK)).collect();
        assert_eq!(allowed, [false, false, false, true]);
        assert_eq!(twins.take_counts(), (4, 0, 0));
        assert_eq!(twins.take_counts(), (0, 0, 0));
    }

    #[test]
    fn zero_rest_never_rests() {
        let mut twins = TwinRest::new(FRAME, 0, 95, 110);
        assert!((0..100).all(|_| twins.refresh(SLOW, SLOW)));
    }

    #[test]
    fn lateness_that_returns_soon_doubles_the_rest_up_to_64_times() {
        let mut twins = TwinRest::new(FRAME, 4, 95, 110);
        let mut lengths = Vec::new();
        for _ in 0..9 {
            while twins.refresh(QUICK, SLOW) {}
            lengths.push(twins.take_counts().2);
            while !twins.refresh(QUICK, FRAME) {}
        }
        assert_eq!(lengths, [4, 8, 16, 32, 64, 128, 256, 256, 256]);
    }

    #[test]
    fn percentiles_use_the_nearest_rank() {
        assert_eq!(percentiles(&mut []), [0.0; 3]);
        assert_eq!(percentiles(&mut [7.0]), [7.0; 3]);
        let mut samples: Vec<f32> = (1..=100).rev().map(|n| n as f32).collect();
        assert_eq!(percentiles(&mut samples), [50.0, 95.0, 99.0]);
    }
}
