//! Platform-independent controller mapping and motion/cursor configuration.
use crate::settings::{Advanced, Binding, FastForwardMode, LeftStick, RightStick, TOUCH_FAST_FORWARD_KEY};
use std::collections::BTreeSet;
use zakuro_core::services::hid::{InputState, MotionSample, PadState};

#[derive(Clone, Default)]
pub struct VirtualInput {
    pub buttons: u32,
    pub touch: Option<(u16, u16)>,
    pub sticks: [Option<[f32; 2]>; 2],
    pub keys: BTreeSet<i32>,
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn fast_forward_accepts_all_key_sources_releases_and_never_reaches_guest_or_motion() {
        let settings=Advanced::parse(r#"{"stick_motion":true,"controller_bindings":{"106":"fast_forward"}}"#).unwrap();
        let mut input=Input::default();
        let mut virtual_input=VirtualInput::default();
        assert!(!input.fast_forward(&settings,&virtual_input).up);
        input.keys.insert(106);
        assert!(input.fast_forward(&settings,&virtual_input).up);
        input.state.c_stick_x=1.0;
        let guest=input.configured(&settings,&virtual_input,None);
        assert!(guest.buttons.is_empty());
        assert_eq!(guest.tilt,[0.0,0.0]);
        input.keys.clear();
        assert!(!input.fast_forward(&settings,&virtual_input).up);
        virtual_input.keys.insert(106);
        assert!(input.fast_forward(&settings,&virtual_input).up);
        input.axes.insert(106);
        virtual_input.keys.clear();
        assert!(input.fast_forward(&settings,&virtual_input).up);
        input.axes.clear();
        assert!(!input.fast_forward(&settings,&virtual_input).up);
    }
    #[test]
    fn the_triggers_step_fast_forward_unless_another_setting_uses_them() {
        let settings = Advanced::default();
        let mut input = Input::default();
        // the right trigger as a key and an axis at once is one control, and neither trigger reaches the game
        input.keys.insert(105);
        input.axes.insert(105);
        assert_eq!(input.fast_forward(&settings, &VirtualInput::default()), FastForwardHeld { up: true, down: false, cycle: false });
        input.keys.insert(104);
        assert!(input.fast_forward(&settings, &VirtualInput::default()).down);
        assert!(input.configured(&settings, &VirtualInput::default(), None).buttons.is_empty());
        // a tap that ended before the loop still counts once
        let mut tapped = Input::default();
        tapped.latched.insert(105);
        assert!(tapped.fast_forward(&settings, &VirtualInput::default()).up);
        tapped.configured(&settings, &VirtualInput::default(), None);
        assert!(!tapped.fast_forward(&settings, &VirtualInput::default()).up);
        // the on-screen button
        let mut touch = VirtualInput::default();
        touch.keys.insert(TOUCH_FAST_FORWARD_KEY);
        assert_eq!(Input::default().fast_forward(&settings, &touch), FastForwardHeld { up: false, down: false, cycle: true });
        // an explicit binding wins; the cursor's click and the stick-motion gate keep their trigger
        let rebound = Advanced::parse(r#"{"controller_bindings":{"104":"zl","105":"zr","107":"fast_forward_down"}}"#).unwrap();
        assert_eq!((rebound.binding(104), rebound.binding(105), rebound.binding(107)), (Some(Binding::Zl), Some(Binding::Zr), Some(Binding::FastForwardDown)));
        let cursor = Advanced { right_stick: RightStick::Cursor, ..Advanced::default() };
        assert_eq!((cursor.binding(104), cursor.binding(105)), (Some(Binding::FastForwardDown), Some(Binding::Zr)));
        let gate = Advanced { stick_motion: true, tilt_button: crate::settings::TiltButton::L2, ..Advanced::default() };
        assert_eq!((gate.binding(104), gate.binding(105)), (Some(Binding::Zl), Some(Binding::FastForward)));
    }
    #[test]
    fn one_screen_gives_the_left_trigger_the_touch_screen_and_the_right_one_goes_round() {
        use crate::settings::{Layout, TiltButton};
        let none = VirtualInput::default();
        let one = Advanced { layout: Layout::OneScreen, ..Advanced::default() };
        assert_eq!((one.binding(104), one.binding(105)), (Some(Binding::TouchScreen), Some(Binding::FastForward)));
        assert_eq!(Advanced::default().binding(104), Some(Binding::FastForwardDown));
        // nothing steps down, so the right trigger goes round
        let mut input = Input::default();
        input.keys.insert(105);
        assert_eq!(input.fast_forward(&one, &none), FastForwardHeld { up: false, down: false, cycle: true });
        // a press shows or hides the bottom screen once while held, and never reaches the game
        let mut input = Input::default();
        input.keys.insert(104);
        assert!(input.pressed(&one, &none, Binding::TouchScreen));
        assert!(!input.pressed(&one, &none, Binding::TouchScreen));
        assert!(input.configured(&one, &none, None).buttons.is_empty());
        input.keys.clear();
        assert!(!input.pressed(&one, &none, Binding::TouchScreen));
        // a tap that ended before the loop counts too
        input.latched.insert(104);
        assert!(input.pressed(&one, &none, Binding::TouchScreen));
        // bindings move it, and slower bound elsewhere keeps the right trigger stepping up
        let rebound = Advanced::parse(r#"{"layout":"one_screen","controller_bindings":{"104":"zl","107":"touch_screen","106":"fast_forward_down"}}"#).unwrap();
        assert_eq!((rebound.binding(104), rebound.binding(107)), (Some(Binding::Zl), Some(Binding::TouchScreen)));
        let mut input = Input::default();
        input.keys.insert(105);
        assert_eq!(input.fast_forward(&rebound, &none), FastForwardHeld { up: true, down: false, cycle: false });
        // the stick-motion gate keeps its trigger, and the touch screen bound there does not open the gate
        let gate = Advanced { layout: Layout::OneScreen, stick_motion: true, tilt_button: TiltButton::L2, ..Advanced::default() };
        assert_eq!(gate.binding(104), Some(Binding::Zl));
        let bound = Advanced { controller_bindings: [(104, Binding::TouchScreen)].into(), ..gate };
        let mut input = Input::default();
        input.keys.insert(104);
        input.state.c_stick_x = 1.0;
        assert_eq!(input.configured(&bound, &none, None).tilt, [0.0, 0.0]);
    }
    #[test]
    fn quick_save_and_load_are_unbound_until_the_player_binds_them_and_act_once_per_press() {
        let none = VirtualInput::default();
        let defaults = Advanced::default();
        let mut input = Input::default();
        // no controller button does either by default, and a press of one that is bound elsewhere does not either
        for code in 0..=1024 {
            assert!(!matches!(defaults.binding(code), Some(Binding::QuickSave | Binding::QuickLoad)), "code {code}");
        }
        input.keys.extend([96, 97, 110, 111]);
        assert!(!input.pressed(&defaults, &none, Binding::QuickSave) && !input.pressed(&defaults, &none, Binding::QuickLoad));
        // a key with no job of its own (an extra button of a handheld) takes either, and neither is a guest button or the
        // stick-motion gate
        let bound = Advanced::parse(r#"{"stick_motion":true,"controller_bindings":{"110":"quick_save","111":"quick_load"}}"#).unwrap();
        assert_eq!((bound.binding(110), bound.binding(111)), (Some(Binding::QuickSave), Some(Binding::QuickLoad)));
        let mut input = Input::default();
        input.keys.insert(110);
        input.state.c_stick_x = 1.0;
        let guest = input.configured(&bound, &none, None);
        assert!(guest.buttons.is_empty());
        assert_eq!(guest.tilt, [0.0, 0.0]);
        // once while held, once more after a release, and each binding on its own
        let mut input = Input::default();
        input.keys.insert(110);
        assert!(input.pressed(&bound, &none, Binding::QuickSave));
        assert!(!input.pressed(&bound, &none, Binding::QuickSave));
        assert!(!input.pressed(&bound, &none, Binding::QuickLoad));
        input.keys.insert(111);
        assert!(input.pressed(&bound, &none, Binding::QuickLoad));
        assert!(!input.pressed(&bound, &none, Binding::QuickSave));
        input.keys.clear();
        assert!(!input.pressed(&bound, &none, Binding::QuickSave) && !input.pressed(&bound, &none, Binding::QuickLoad));
        input.keys.insert(110);
        assert!(input.pressed(&bound, &none, Binding::QuickSave));
        // a tap that ended before the loop counts
        input.keys.clear();
        input.latched.insert(111);
        assert!(input.pressed(&bound, &none, Binding::QuickLoad));
        // the pause a quick save causes forgets the held key; its auto-repeats after the resume are not new presses,
        // a real press is, and the game's own buttons repeat as before
        assert!(bound.ignores_repeat(110, 1) && bound.ignores_repeat(111, 7));
        assert!(!bound.ignores_repeat(110, 0) && !bound.ignores_repeat(96, 3));
        let with_touch_screen = Advanced { layout: crate::settings::Layout::OneScreen, ..Advanced::default() };
        assert!(with_touch_screen.ignores_repeat(104, 1) && !Advanced::default().ignores_repeat(104, 1));
    }
    /// One loop of the game: the press-once checks, then the game's input, which forgets `latched`.
    fn quick_save_loop(input: &mut Input, settings: &Advanced) -> bool {
        let none = VirtualInput::default();
        let fired = input.pressed(settings, &none, Binding::QuickSave);
        input.configured(settings, &none, None);
        fired
    }
    /// A joystick event with R2 past half (`held`) or not, and nothing else held.
    fn r2(held: bool) -> [(bool, i32); 6] {
        [(false, 21), (false, 22), (false, 19), (false, 20), (false, 104), (held, 105)]
    }
    #[test]
    fn a_quick_save_trigger_held_through_the_pause_saves_once() {
        // R2 is a key and an axis at once, as on the AYN Thor (BTN_TR2 and ABS_GAS)
        let pad = Advanced::parse(r#"{"controller_bindings":{"105":"quick_save"}}"#).unwrap();
        let pressed = |input: &mut Input| {
            input.key_down(&pad, 105, 0);
            input.joystick(r2(true));
        };
        let mut input = Input::default();
        pressed(&mut input);
        assert!(quick_save_loop(&mut input, &pad));
        // the quick save's pause and its save each clear the input; the loops after the resume see nothing held
        let mut input = input.cleared(&pad).cleared(&pad);
        assert!(input.keys.is_empty() && input.axes.is_empty());
        assert!(!quick_save_loop(&mut input, &pad) && !quick_save_loop(&mut input, &pad));
        // still held: the key repeats
        input.key_down(&pad, 105, 1);
        assert!(!quick_save_loop(&mut input, &pad));
        // let go: the key goes up before the axis has moved; the axis then moves, still past half; its last motion
        // past half and its first under it come in one read
        input.key_up(105);
        assert!(!quick_save_loop(&mut input, &pad));
        input.joystick(r2(true));
        assert!(!quick_save_loop(&mut input, &pad));
        input.joystick(r2(true));
        input.joystick(r2(false));
        assert!(!quick_save_loop(&mut input, &pad));
        assert!(!quick_save_loop(&mut input, &pad));
        // pressed again: a new save
        pressed(&mut input);
        assert!(quick_save_loop(&mut input, &pad));

        // let go while the menu had the events: seen there, so the next press saves
        let mut input = input.cleared(&pad);
        input.joystick_while_paused(r2(true));
        input.key_up(105);
        input.joystick_while_paused(r2(false));
        assert!(input.axes.is_empty() && !quick_save_loop(&mut input, &pad));
        pressed(&mut input);
        assert!(quick_save_loop(&mut input, &pad));

        // a button that is only a key, let go unseen (the window had lost focus): pressing it again is a new press
        let button = Advanced::parse(r#"{"controller_bindings":{"110":"quick_save"}}"#).unwrap();
        let mut input = Input::default();
        input.key_down(&button, 110, 0);
        assert!(quick_save_loop(&mut input, &button));
        let mut input = input.cleared(&button);
        assert!(!quick_save_loop(&mut input, &button));
        input.key_down(&button, 110, 0);
        assert!(quick_save_loop(&mut input, &button));

        // R2's key trips later in the press than the axis passes half: its key down is the same press
        let mut input = Input::default();
        input.joystick(r2(true));
        assert!(quick_save_loop(&mut input, &pad));
        let mut input = input.cleared(&pad);
        input.key_down(&pad, 105, 0);
        input.joystick(r2(true));
        assert!(!quick_save_loop(&mut input, &pad));
        input.key_up(105);
        input.joystick(r2(false));
        assert!(!quick_save_loop(&mut input, &pad));
        pressed(&mut input);
        assert!(quick_save_loop(&mut input, &pad));

        // R2's key trips first and the axis passes half only after the clear; the key goes up last
        let mut input = Input::default();
        input.key_down(&pad, 105, 0);
        assert!(quick_save_loop(&mut input, &pad));
        let mut input = input.cleared(&pad);
        input.joystick(r2(true));
        assert!(!quick_save_loop(&mut input, &pad));
        input.joystick(r2(false));
        assert!(!quick_save_loop(&mut input, &pad));
        input.key_up(105);
        assert!(!quick_save_loop(&mut input, &pad));
        pressed(&mut input);
        assert!(quick_save_loop(&mut input, &pad));

        // two controls do a quick save: the one held at the clear is let go while the other went down meanwhile; no
        // save until both are up
        let two = Advanced::parse(r#"{"controller_bindings":{"105":"quick_save","110":"quick_save"}}"#).unwrap();
        let mut input = Input::default();
        input.key_down(&two, 110, 0);
        assert!(quick_save_loop(&mut input, &two));
        let mut input = input.cleared(&two);
        input.joystick(r2(true));
        assert!(!quick_save_loop(&mut input, &two));
        input.key_up(110);
        assert!(!quick_save_loop(&mut input, &two) && !quick_save_loop(&mut input, &two));
        input.joystick(r2(false));
        assert!(!quick_save_loop(&mut input, &two));
        input.joystick(r2(true));
        assert!(quick_save_loop(&mut input, &two));

        // a trigger with no key: seen let go, then pressed again in a later loop
        let mut input = Input::default();
        input.joystick(r2(true));
        assert!(quick_save_loop(&mut input, &pad));
        let mut input = input.cleared(&pad);
        input.joystick(r2(true));
        assert!(!quick_save_loop(&mut input, &pad));
        input.joystick(r2(false));
        assert!(!quick_save_loop(&mut input, &pad));
        input.joystick(r2(true));
        assert!(quick_save_loop(&mut input, &pad));

        // let go before the clear (only `latched` has it), or held only on the touch screen, which a clear lets go
        // too: not held at the clear
        let mut input = Input::default();
        input.latched.insert(105);
        assert!(quick_save_loop(&mut input, &pad));
        let mut input = input.cleared(&pad);
        input.joystick(r2(true));
        assert!(quick_save_loop(&mut input, &pad));
        let mut touch = VirtualInput::default();
        touch.keys.insert(105);
        let mut input = Input::default();
        assert!(input.pressed(&pad, &touch, Binding::QuickSave));
        let mut input = input.cleared(&pad);
        assert!(input.pressed(&pad, &touch, Binding::QuickSave));
    }
    #[test]
    fn fast_forward_steps_as_the_owner_laid_out() {
        use FastForwardMode::{Hold, Toggle};
        const NONE: FastForwardHeld = FastForwardHeld { up: false, down: false, cycle: false };
        const UP: FastForwardHeld = FastForwardHeld { up: true, ..NONE };
        const DOWN: FastForwardHeld = FastForwardHeld { down: true, ..NONE };
        const CYCLE: FastForwardHeld = FastForwardHeld { cycle: true, ..NONE };
        let mut fast = FastForward::default();
        // toggle, top 3: right once is 2x, again 3x, and no further; holding it is still one press
        assert_eq!(fast.step(Toggle, 3, NONE), 1);
        assert_eq!(fast.step(Toggle, 3, UP), 2);
        assert_eq!(fast.step(Toggle, 3, UP), 2);
        assert_eq!(fast.step(Toggle, 3, NONE), 2);
        assert_eq!(fast.step(Toggle, 3, UP), 3);
        fast.step(Toggle, 3, NONE);
        assert_eq!(fast.step(Toggle, 3, UP), 3);
        // left steps down 3, 2, 1 and does nothing at 1
        for level in [2, 1, 1] {
            fast.step(Toggle, 3, NONE);
            assert_eq!(fast.step(Toggle, 3, DOWN), level);
        }
        // top 2 stops at 2x; lowering the top while faster brings the level down to it
        fast.step(Toggle, 2, NONE);
        assert_eq!(fast.step(Toggle, 2, UP), 2);
        fast.step(Toggle, 2, NONE);
        assert_eq!(fast.step(Toggle, 2, UP), 2);
        fast.step(Toggle, 3, NONE);
        assert_eq!(fast.step(Toggle, 3, UP), 3);
        assert_eq!(fast.step(Toggle, 2, NONE), 2);
        // the on-screen button goes round: up to the top, then off
        let mut touch = FastForward::default();
        for level in [2, 3, 1, 2] {
            assert_eq!(touch.step(Toggle, 3, CYCLE), level);
            touch.step(Toggle, 3, NONE);
        }
        // hold: the top speed while held, with no levels between; left does nothing
        let mut hold = FastForward::default();
        assert_eq!(hold.step(Hold, 3, UP), 3);
        assert_eq!(hold.step(Hold, 3, UP), 3);
        assert_eq!(hold.step(Hold, 3, FastForwardHeld { down: true, ..UP }), 3);
        assert_eq!(hold.step(Hold, 3, DOWN), 1);
        assert_eq!(hold.step(Hold, 2, CYCLE), 2);
        assert_eq!(hold.step(Hold, 2, NONE), 1);
        // changing the mode drops the level: one toggled on doesn't stay when holding takes over, or the reverse
        assert_eq!(fast.step(Hold, 3, NONE), 1);
        assert_eq!(hold.step(Hold, 3, UP), 3);
        assert_eq!(hold.step(Toggle, 3, UP), 1);
    }
    #[test]
    fn a_press_released_before_the_frame_still_counts_for_that_frame() {
        let settings = Advanced::parse(r#"{"controller_bindings":{"96":"a"}}"#).unwrap();
        let mut input = Input::default();
        // down and up between two frames, as Input::read leaves it with latching on
        input.latched.insert(96);
        input.latched_touch = Some((10, 20));
        let first = input.configured(&settings, &VirtualInput::default(), None);
        assert_eq!(first.buttons, PadState::A);
        assert_eq!(first.touch, Some((10, 20)));
        let next = input.configured(&settings, &VirtualInput::default(), None);
        assert!(next.buttons.is_empty());
        assert_eq!(next.touch, None);
        assert_eq!(input.short_presses, 1);
        let off = Advanced::parse(r#"{"controller_bindings":{"96":"a"},"latch_short_presses":false}"#).unwrap();
        input.latched.insert(96);
        assert!(input.configured(&off, &VirtualInput::default(), None).buttons.is_empty());
        assert_eq!(input.short_presses, 2);
    }
    #[test]
    fn all_seven_motion_gates_and_independent_tilt_inversion_work() {
        use crate::settings::TiltButton;
        for gate in [
            TiltButton::Always,
            TiltButton::L1,
            TiltButton::L2,
            TiltButton::R1,
            TiltButton::R2,
            TiltButton::L3,
            TiltButton::R3,
        ] {
            let settings = Advanced {
                stick_motion: true,
                tilt_button: gate,
                reverse_tilt_x: true,
                reverse_tilt_y: true,
                ..Advanced::default()
            };
            let mut input = Input::default();
            input.state.c_stick_x = 1.0;
            input.state.c_stick_y = 1.0;
            if let Some(code) = gate.keycode() {
                assert_eq!(
                    input
                        .configured(&settings, &VirtualInput::default(), None)
                        .tilt,
                    [0.0, 0.0]
                );
                input.keys.insert(code);
            }
            let result = input.configured(&settings, &VirtualInput::default(), None);
            assert_eq!(result.tilt, [-1.0, 1.0]);
            assert_eq!(result.buttons, PadState::empty());
            assert_eq!((result.c_stick_x, result.c_stick_y), (0.0, 0.0));
            if gate.guest_bits() != 0 {
                input.keys.clear();
                let virtual_input = VirtualInput {
                    buttons: gate.guest_bits(),
                    ..VirtualInput::default()
                };
                assert_eq!(
                    input.configured(&settings, &virtual_input, None).tilt,
                    [-1.0, 1.0]
                );
            }
        }
    }

    #[test]
    fn explicit_bindings_override_presets_and_virtual_masks_stay_guest_buttons() {
        let settings = Advanced::parse(
            r#"{"button_mapping":"xbox","controller_bindings":{"96":"x","97":"none","19":"zr"}}"#,
        )
        .unwrap();
        let mut input = Input::default();
        input.keys.extend([96, 97, 99, 19]);
        input.axes.insert(19);
        let virtual_input = VirtualInput {
            buttons: PadState::A.bits(),
            ..VirtualInput::default()
        };
        let result = input.configured(&settings, &virtual_input, None);
        assert_eq!(
            result.buttons,
            PadState::A | PadState::X | PadState::Y | PadState::ZR
        );
        // Two physical inputs bound to one guest button must release independently.
        let settings = Advanced::parse(r#"{"controller_bindings":{"96":"a","97":"a"}}"#).unwrap();
        input.keys = [96, 97].into_iter().collect();
        input.axes.clear();
        input.keys.remove(&96);
        assert_eq!(
            input
                .configured(&settings, &VirtualInput::default(), None)
                .buttons,
            PadState::A
        );
    }

    #[test]
    fn sticks_motion_gate_and_device_gyro_have_distinct_paths() {
        let settings = Advanced::parse(r#"{"left_stick":"dpad","stick_motion":true,"gyro_sensitivity":2,"gyro_invert_y":true,"stick_motion_sensitivity":3}"#).unwrap();
        let mut input = Input::default();
        input.state.circle_x = 1.0;
        input.state.c_stick_y = 1.0;
        let motion = Some(MotionSample {
            acceleration: [0.0, -1.0, 0.0],
            angular_velocity: [1.0, 2.0, 3.0],
        });
        let result = input.configured(&settings, &VirtualInput::default(), motion);
        assert_eq!(result.circle_x, 0.0);
        assert!(result.buttons.contains(PadState::RIGHT));
        assert_eq!(result.motion.unwrap().angular_velocity, [2.0, -4.0, 6.0]);
        assert_eq!(result.c_stick_y, 1.0);
        input.keys.insert(106);
        let result = input.configured(&settings, &VirtualInput::default(), motion);
        assert_eq!(result.motion, None);
        assert_eq!(result.tilt, [0.0, -3.0]);
        assert_eq!(result.c_stick_y, 0.0);
        let settings = Advanced {
            motion_enabled: false,
            ..Advanced::default()
        };
        assert_eq!(
            input
                .configured(&settings, &VirtualInput::default(), motion)
                .motion,
            None
        );
    }

    #[test]
    fn cursor_click_release_and_stick_release_do_not_leave_stale_input() {
        let settings = Advanced {
            right_stick: RightStick::Cursor,
            ..Advanced::default()
        };
        let mut input = Input::default();
        let virtual_input = VirtualInput {
            sticks: [Some([0.0, 0.0]), Some([1.0, 1.0])],
            buttons: PadState::ZR.bits(),
            ..VirtualInput::default()
        };
        let result = input.configured(&settings, &virtual_input, None);
        assert_eq!(result.touch, Some((164, 116)));
        assert!(!result.buttons.contains(PadState::ZR));
        assert_eq!((result.c_stick_x, result.c_stick_y), (0.0, 0.0));
        let result = input.configured(&settings, &VirtualInput::default(), None);
        assert_eq!(result.touch, None);
        assert_eq!(input.cursor, [164.0, 116.0]);
    }
}
/// The fast-forward controls held in one loop of the runtime.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct FastForwardHeld {
    /// a control bound to Fast forward (the right trigger)
    pub up: bool,
    /// a control bound to Fast forward: slower (the left trigger, outside the one-screen layout)
    pub down: bool,
    /// the on-screen button, or Fast forward's control while none steps down: it goes round, from the top level back
    /// to off
    pub cycle: bool,
}

/// The fast-forward level, a multiple of the game's speed: 1 is off.
#[derive(Debug, Default)]
pub struct FastForward {
    /// levels above 1
    steps: i32,
    mode: FastForwardMode,
    was: FastForwardHeld,
}
impl FastForward {
    /// The level after this loop's controls. Toggle: a new press steps it, up to `max` or down to 1. Hold: `max`
    /// while a speed-up control is held, and stepping down does nothing.
    pub fn step(&mut self, mode: FastForwardMode, max: i32, held: FastForwardHeld) -> i32 {
        let top = max - 1;
        if mode != self.mode {
            // a level reached by toggling doesn't stay once holding is what keeps it, and the other way round
            (self.mode, self.steps) = (mode, 0);
        }
        match mode {
            FastForwardMode::Hold => self.steps = if held.up || held.cycle { top } else { 0 },
            FastForwardMode::Toggle => {
                if held.up && !self.was.up {
                    self.steps += 1;
                }
                if held.down && !self.was.down {
                    self.steps -= 1;
                }
                if held.cycle && !self.was.cycle {
                    self.steps = if self.steps >= top { 0 } else { self.steps + 1 };
                }
                self.steps = self.steps.clamp(0, top);
            }
        }
        self.was = held;
        self.steps + 1
    }
}

pub struct Input {
    pub state: InputState,
    pub keys: BTreeSet<i32>,
    pub axes: BTreeSet<i32>,
    /// Keys/axes that went down, and the touch made, since the last frame: a press and
    /// release between two frames still reaches the game for one (`latch_short_presses`).
    pub latched: BTreeSet<i32>,
    pub latched_touch: Option<(u16, u16)>,
    /// Presses that went down and up between two frames, for the benchmark line.
    pub short_presses: u32,
    #[cfg(target_os = "android")]
    pub finger: Option<i32>,
    /// A finger went down beside the bottom screen floated over the top one (the one-screen layout), which sends it
    /// away; the runtime takes this.
    #[cfg(target_os = "android")]
    pub sent_bottom_away: bool,
    pub cursor: [f32; 2],
    /// The press-once bindings (`pressed`) that were held in the last loop.
    held_last_loop: Vec<Binding>,
    /// The press-once bindings a controller key or trigger held when the input was cleared (`cleared`), and the keys
    /// and axes (by key code) that held them, each until it is seen let go.
    held_at_clear: Vec<Binding>,
    keys_held_at_clear: BTreeSet<i32>,
    axes_held_at_clear: BTreeSet<i32>,
}
impl Default for Input {
    fn default() -> Self {
        Self {
            state: InputState::default(),
            keys: BTreeSet::new(),
            axes: BTreeSet::new(),
            latched: BTreeSet::new(),
            latched_touch: None,
            short_presses: 0,
            #[cfg(target_os = "android")]
            finger: None,
            #[cfg(target_os = "android")]
            sent_bottom_away: false,
            cursor: [160.0, 120.0],
            held_last_loop: Vec::new(),
            held_at_clear: Vec::new(),
            keys_held_at_clear: BTreeSet::new(),
            axes_held_at_clear: BTreeSet::new(),
        }
    }
}
impl Input {
    /// The input with nothing held, as after a pause, a lost window or a state saved or loaded. A press-once binding
    /// (`pressed`) that a controller key or trigger holds now stays held until each of those is seen let go: a quick
    /// save pauses the game and saves, and a trigger still down after the resume would otherwise press again on its
    /// next motion and save again. (A held key's auto-repeats are dropped as they come, `Advanced::ignores_repeat`.)
    pub fn cleared(&self, settings: &Advanced) -> Self {
        let mut next = Self {
            held_at_clear: self.held_at_clear.clone(),
            keys_held_at_clear: self.keys_held_at_clear.clone(),
            axes_held_at_clear: self.axes_held_at_clear.clone(),
            ..Self::default()
        };
        for binding in &self.held_last_loop {
            let bound = |code: &&i32| settings.binding(**code) == Some(*binding);
            let keys: Vec<i32> = self.keys.iter().filter(bound).copied().collect();
            let axes: Vec<i32> = self.axes.iter().filter(bound).copied().collect();
            if keys.is_empty() && axes.is_empty() {
                continue;
            }
            if !next.held_at_clear.contains(binding) {
                next.held_at_clear.push(*binding);
            }
            next.keys_held_at_clear.extend(keys);
            next.axes_held_at_clear.extend(axes);
        }
        next
    }
    /// What is held for fast forward now. A press let go before this loop still counts (`latched`), so call this
    /// before `configured`, which forgets those.
    pub fn fast_forward(&self, settings: &Advanced, virtual_input: &VirtualInput) -> FastForwardHeld {
        let up = self.holds(settings, virtual_input, Binding::FastForward);
        let goes_round = !settings.steps_fast_forward_down();
        FastForwardHeld {
            up: up && !goes_round,
            down: self.holds(settings, virtual_input, Binding::FastForwardDown),
            cycle: virtual_input.keys.contains(&TOUCH_FAST_FORWARD_KEY) || (up && goes_round),
        }
    }
    /// Whether a control bound to `wanted` went down since the last loop, for a binding that does something once (Touch
    /// screen, Quick save, Quick load): a press held across loops, or across a clear (`cleared`), counts once. As `fast_forward`, call it before
    /// `configured`.
    pub fn pressed(&mut self, settings: &Advanced, virtual_input: &VirtualInput, wanted: Binding) -> bool {
        if self.held_at_clear.contains(&wanted) {
            // held at a clear: it may press again once every key and axis that held it was seen let go and it is
            // then held nowhere for a loop (another control bound to it may have gone down meanwhile)
            if !self.held_from_clear(settings, wanted) && !self.holds(settings, virtual_input, wanted) {
                self.held_at_clear.retain(|held| *held != wanted);
            }
            return false;
        }
        let held = self.holds(settings, virtual_input, wanted);
        let was_held = self.held_last_loop.contains(&wanted);
        match (held, was_held) {
            (true, false) => self.held_last_loop.push(wanted),
            (false, true) => self.held_last_loop.retain(|binding| *binding != wanted),
            _ => {}
        }
        held && !was_held
    }
    /// A controller key bound to something went down: pressed (`repeat_count` 0) or repeated while held.
    pub fn key_down(&mut self, settings: &Advanced, code: i32, repeat_count: i32) {
        if settings.ignores_repeat(code, repeat_count) {
            return;
        }
        if repeat_count == 0 && self.keys_held_at_clear.remove(&code) {
            // it went up unseen (the window had lost focus): a new press, unless an axis still holds the binding from
            // the clear (a trigger that is also a key may reach the key's own threshold later in the same press)
            if let Some(binding) = settings.binding(code).filter(|binding| !self.held_from_clear(settings, *binding)) {
                self.held_at_clear.retain(|held| *held != binding);
            }
        }
        self.keys.insert(code);
        self.latched.insert(code);
    }
    /// A controller key went up, also while the app's menu has the game paused.
    pub fn key_up(&mut self, code: i32) {
        self.keys.remove(&code);
        self.keys_held_at_clear.remove(&code);
    }
    /// A joystick event's d-pad directions and triggers, each held or not, with the key code it counts as.
    pub fn joystick(&mut self, buttons: [(bool, i32); 6]) {
        self.axes.clear();
        for (held, code) in buttons {
            if held {
                self.axes.insert(code);
                self.latched.insert(code);
            } else {
                self.axes_held_at_clear.remove(&code);
            }
        }
    }
    /// A joystick event while the app's menu has the game paused (the menu takes it): only what it lets go counts.
    pub fn joystick_while_paused(&mut self, buttons: [(bool, i32); 6]) {
        for (held, code) in buttons {
            if !held {
                self.axes_held_at_clear.remove(&code);
            }
        }
    }
    /// Whether a key or axis that held `binding` at a clear is not yet seen let go.
    fn held_from_clear(&self, settings: &Advanced, binding: Binding) -> bool {
        self.keys_held_at_clear.iter().chain(&self.axes_held_at_clear).any(|code| settings.binding(*code) == Some(binding))
    }
    /// Whether a control bound to `wanted` is held, or was pressed since the last loop (`latched`).
    fn holds(&self, settings: &Advanced, virtual_input: &VirtualInput, wanted: Binding) -> bool {
        self.keys.union(&virtual_input.keys).chain(&self.axes).chain(&self.latched)
            .any(|code| settings.binding(*code) == Some(wanted))
    }

    pub fn configured(
        &mut self,
        settings: &Advanced,
        virtual_input: &VirtualInput,
        motion: Option<MotionSample>,
    ) -> InputState {
        let mut input = self.state;
        let short: Vec<i32> = self.latched.iter().filter(|code| !self.keys.contains(code) && !self.axes.contains(code)).copied().collect();
        self.short_presses += short.len() as u32;
        let latched_touch = self.latched_touch.take();
        self.latched.clear();
        let short = if settings.latch_short_presses { short } else { Vec::new() };
        input.buttons = PadState::from_bits_truncate(virtual_input.buttons);
        let selected_gate = settings.tilt_button.keycode();
        let gated = settings.stick_motion && settings.stick_motion_gate;
        let mut motion_gate = selected_gate.is_none()
            || (settings.tilt_button.guest_bits() & virtual_input.buttons != 0);
        for code in self.keys.union(&virtual_input.keys).chain(&self.axes).chain(&short) {
            let gate_key = !settings.binding(*code).is_some_and(Binding::is_emulator_control)
                && (selected_gate == Some(*code)
                    || settings.controller_bindings.get(code) == Some(&Binding::MotionGate));
            motion_gate |= gate_key;
            if let Some(binding) = settings.binding(*code) {
                if !(gated && gate_key) {
                    input.buttons |= PadState::from_bits_truncate(binding.bits());
                }
            }
        }
        if gated && motion_gate {
            input.buttons.remove(PadState::from_bits_truncate(
                settings.tilt_button.guest_bits(),
            ));
        }
        let [left_x, left_y] = virtual_input.sticks[0]
            .unwrap_or([input.circle_x, input.circle_y])
            .map(|v| settings.axis(v));
        let [right_x, right_y] = virtual_input.sticks[1]
            .unwrap_or([input.c_stick_x, input.c_stick_y])
            .map(|v| settings.axis(v));
        input.circle_x = left_x;
        input.circle_y = left_y;
        input.c_stick_x = right_x;
        input.c_stick_y = right_y;
        if settings.left_stick == LeftStick::Dpad {
            input.buttons |= zakuro_core::services::hid::directions(
                left_x,
                left_y,
                [
                    PadState::RIGHT,
                    PadState::LEFT,
                    PadState::UP,
                    PadState::DOWN,
                ],
            );
            input.circle_x = 0.0;
            input.circle_y = 0.0;
        }
        input.touch = virtual_input.touch.or(input.touch).or(latched_touch.filter(|_| settings.latch_short_presses));
        input.motion = motion
            .filter(|_| settings.motion_enabled)
            .map(|mut sample| {
                sample.angular_velocity = settings.gyro(sample.angular_velocity);
                sample
            });
        let stick_motion = settings.stick_motion && (!settings.stick_motion_gate || motion_gate);
        if stick_motion {
            input.motion = None;
            input.tilt = [
                right_x
                    * settings.stick_motion_sensitivity
                    * if settings.reverse_tilt_x { -1.0 } else { 1.0 },
                -right_y
                    * settings.stick_motion_sensitivity
                    * if settings.reverse_tilt_y { -1.0 } else { 1.0 },
            ];
            input.c_stick_x = 0.0;
            input.c_stick_y = 0.0;
        } else if settings.right_stick == RightStick::Cursor {
            self.cursor[0] =
                (self.cursor[0] + right_x * settings.cursor_speed * 4.0).clamp(0.0, 319.0);
            self.cursor[1] =
                (self.cursor[1] - right_y * settings.cursor_speed * 4.0).clamp(0.0, 239.0);
            if input.buttons.contains(PadState::ZR) {
                input.touch = Some((self.cursor[0] as u16, self.cursor[1] as u16));
            }
            input.buttons.remove(PadState::ZR);
            input.c_stick_x = 0.0;
            input.c_stick_y = 0.0;
        }
        input
    }
}
