use crate::settings::{Advanced, Filter, Layout, StereoMode};
use zakuro_gpu::{Panel, ScreenFilter, ScreenLayout, Shown, Stereo, Viewport};

pub fn display(settings: &Advanced, external: bool, connected: bool) -> Advanced {
    let mut result = settings.clone();
    if settings.dual_display && connected {
        result.layout = if external {
            Layout::BottomOnly
        } else {
            Layout::TopOnly
        };
        if external {
            result.stretch = settings.external_stretch;
            result.dock_bottom = settings.device_hud;
        }
        if external != settings.swap_screens {
            result.stereo = StereoMode::Off;
        }
    }
    result
}

pub fn layout(settings: &Advanced) -> ScreenLayout {
    match settings.layout {
        Layout::Stacked => ScreenLayout::Stacked,
        Layout::SideBySide => ScreenLayout::SideBySide,
        Layout::TopOnly => ScreenLayout::TopOnly,
        Layout::BottomOnly => ScreenLayout::BottomOnly,
        Layout::LargeTop => ScreenLayout::LargeTop,
        // swapping shows the other screen: here, the bottom one over the top. a Gen 6 Pokemon
        // game's scene decides instead while the runtime follows it
        Layout::OneScreen => settings.one_screen_shows.unwrap_or(ScreenLayout::OneScreen {
            bottom: settings.swap_screens,
        }),
    }
}
/// whether the screens trade places. one screen opens its popup instead
/// (`layout`), so it never trades them.
pub fn swapped(settings: &Advanced) -> bool {
    settings.swap_screens && settings.layout != Layout::OneScreen
}
pub fn filter(settings: &Advanced) -> ScreenFilter {
    match settings.filter {
        Filter::Smooth => ScreenFilter::Smooth,
        Filter::Sharp => ScreenFilter::Sharp,
        Filter::Pixels => ScreenFilter::Pixels,
    }
}
pub fn stereo(settings: &Advanced) -> Stereo {
    use zakuro_gpu::StereoMode as Mode;
    Stereo {
        swap: settings.stereo_swap,
        mode: match settings.stereo {
            StereoMode::Off => Mode::Off,
            StereoMode::Anaglyph => Mode::Anaglyph,
            StereoMode::SideBySide => Mode::SideBySide,
            StereoMode::HalfSideBySide => Mode::HalfSideBySide,
            StereoMode::Interlaced => Mode::Interlaced,
        },
    }
}
pub fn places(settings: &Advanced, width: u32, height: u32, right: bool) -> Vec<(Viewport, Shown)> {
    let mut places = zakuro_gpu::backend::place_configured(
        width,
        height,
        layout(settings),
        // ponytail: the Activity's orientation setting turns the window here, so contents stay North; add a setting if a handheld's panel ever needs them turned too
        zakuro_gpu::backend::ScreenOrientation::North,
        settings.top_width,
        settings.integer_scale,
        stereo(settings),
        right,
        settings.stretch,
        swapped(settings),
    );
    if settings.dock_bottom {
        zakuro_gpu::backend::dock_bottom(&mut places, height);
    }
    if settings.phone_layouts.is_some() {
        zakuro_gpu::backend::dock_top(&mut places, width, height);
    }
    places
}
/// ExaltDS on a phone: the layout for the window's shape (`phone_layouts`). True when it changed, so the window's
/// screens have to be placed again.
pub fn follow_window(settings: &mut Advanced, width: u32, height: u32) -> bool {
    let Some([landscape, portrait]) = settings.phone_layouts else {
        return false;
    };
    let wanted = if height > width { portrait } else { landscape };
    let changed = settings.layout != wanted;
    settings.layout = wanted;
    changed
}
/// whether a window point is beside the bottom screen floated over the top one (the one-screen
/// layout's popup), where a touch sends it away.
pub fn beside_floated_bottom(settings: &Advanced, width: u32, height: u32, x: f32, y: f32) -> bool {
    layout(settings).floats_bottom() && touch(settings, width, height, x, y, &[]).is_none()
}
/// the bottom screen's pixel a window point touches: a panel's over the top screen first, then the
/// bottom screen where it is drawn.
pub fn touch(
    settings: &Advanced,
    width: u32,
    height: u32,
    x: f32,
    y: f32,
    panels: &[Panel],
) -> Option<(u16, u16)> {
    let places = places(settings, width, height, true);
    let on_panel = places
        .iter()
        .filter(|(_, shown)| *shown != Shown::Bottom && !panels.is_empty())
        .find_map(|(top, _)| zakuro_gpu::backend::panel_touch(*top, panels, x, y));
    on_panel.or_else(|| {
        places.into_iter().find_map(|(v, shown)| {
            (shown == Shown::Bottom)
                .then(|| crate::transform::touch(x, y, [v.x, v.y, v.width, v.height]))
                .flatten()
        })
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn phone_layouts_follow_the_window_and_portrait_lifts_the_screens() {
        let mut settings = Advanced {
            phone_layouts: Some([Layout::SideBySide, Layout::Stacked]),
            ..Advanced::default()
        };
        assert!(follow_window(&mut settings, 2400, 1080));
        assert_eq!(settings.layout, Layout::SideBySide);
        assert!(!follow_window(&mut settings, 2400, 1080));
        assert!(follow_window(&mut settings, 1080, 2400));
        assert_eq!(settings.layout, Layout::Stacked);
        let portrait = places(&settings, 1080, 2400, true);
        let highest = portrait.iter().map(|(v, _)| v.y).fold(f32::INFINITY, f32::min);
        assert_eq!(highest, 0.0);
        // the bottom screen's middle still touches its middle pixel where it is now drawn
        let (v, _) = portrait.iter().find(|(_, shown)| *shown == Shown::Bottom).unwrap();
        assert_eq!(touch(&settings, 1080, 2400, v.x + v.width / 2.0, v.y + v.height / 2.0, &[]), Some((160, 120)));
        // a landscape window keeps the screens centred
        settings.layout = Layout::Stacked;
        let centred = places(&Advanced::default(), 2400, 1080, true);
        assert_eq!(places(&settings, 2400, 1080, true).iter().map(|(v, _)| v.y).collect::<Vec<_>>(),
            centred.iter().map(|(v, _)| v.y).collect::<Vec<_>>());
    }
    #[test]
    fn physical_displays_split_swap_and_restore_configured_layout() {
        for swap in [false, true] {
            let settings = Advanced {
                dual_display: true,
                swap_screens: swap,
                stereo: StereoMode::Anaglyph,
                ..Advanced::default()
            };
            for external in [false, true] {
                let split = display(&settings, external, true);
                let places = places(&split, 1280, 720, true);
                let bottom = places.iter().find(|(_, shown)| *shown == Shown::Bottom);
                assert_eq!(bottom.is_some(), external != swap);
                if let Some((v, _)) = bottom {
                    assert_eq!(
                        touch(
                            &split,
                            1280,
                            720,
                            v.x + v.width * (160.5 / 320.0),
                            v.y + v.height * (120.5 / 240.0),
                            &[]
                        ),
                        Some((160, 120))
                    );
                } else {
                    assert_eq!(touch(&split, 1280, 720, 640.0, 360.0, &[]), None);
                }
            }
            assert_eq!(display(&settings, false, false), settings);
        }
        let settings = Advanced::default();
        assert_eq!(display(&settings, false, true), settings);
    }
    #[test]
    fn the_device_hud_docks_the_second_displays_bottom_screen() {
        let settings = Advanced { dual_display: true, device_hud: true, ..Advanced::default() };
        // a taller than 4:3 bottom display (the AYN Thor's): the picture goes to the bottom, the space above is free
        let external = display(&settings, true, true);
        let (v, _) = places(&external, 1240, 1080, true).into_iter().find(|(_, s)| *s == Shown::Bottom).unwrap();
        assert_eq!(v.y + v.height, 1080.0);
        assert!(v.y > 100.0);
        assert_eq!(touch(&external, 1240, 1080, v.x + v.width * (160.5 / 320.0), v.y + v.height * (120.5 / 240.0), &[]), Some((160, 120)));
        // the main display is not moved
        assert!(!display(&settings, false, true).dock_bottom);
        let plain = display(&Advanced { device_hud: false, ..settings }, true, true);
        let (centred, _) = places(&plain, 1240, 1080, true).into_iter().find(|(_, s)| *s == Shown::Bottom).unwrap();
        assert!(centred.y > 0.0 && centred.y + centred.height < 1080.0);
    }
    #[test]
    fn physical_displays_have_independent_stretch() {
        let settings = Advanced {
            dual_display: true,
            external_stretch: true,
            ..Advanced::default()
        };
        let main = places(&display(&settings, false, true), 1280, 720, false)[0].0;
        let external = places(&display(&settings, true, true), 1280, 720, false)[0].0;
        assert!(main.width < 1280.0);
        assert_eq!(
            (external.x, external.y, external.width, external.height),
            (0.0, 0.0, 1280.0, 720.0)
        );
        let settings = Advanced {
            stretch: true,
            external_stretch: false,
            ..settings
        };
        assert_eq!(
            places(&display(&settings, false, true), 1280, 720, false)[0]
                .0
                .width,
            1280.0
        );
        assert!(
            places(&display(&settings, true, true), 1280, 720, false)[0]
                .0
                .width
                < 1280.0
        );
    }
    #[test]
    fn every_layout_uses_the_drawn_bottom_viewport_for_touch() {
        for layout in [
            Layout::Stacked,
            Layout::SideBySide,
            Layout::TopOnly,
            Layout::BottomOnly,
            Layout::LargeTop,
            Layout::OneScreen,
        ] {
            for swap in [false, true] {
                for stretch in [false, true] {
                    let settings = Advanced {
                        layout,
                        swap_screens: swap,
                        stretch,
                        ..Advanced::default()
                    };
                    let bottom = places(&settings, 1280, 720, false)
                        .into_iter()
                        .find(|(_, shown)| *shown == Shown::Bottom);
                    if let Some((v, _)) = bottom {
                        assert_eq!(
                            touch(
                                &settings,
                                1280,
                                720,
                                v.x + v.width * (160.5 / 320.0),
                                v.y + v.height * (120.5 / 240.0),
                                &[]
                            ),
                            Some((160, 120))
                        );
                    } else {
                        assert_eq!(touch(&settings, 1280, 720, 640.0, 360.0, &[]), None);
                    }
                }
            }
        }
    }
    #[test]
    fn one_screen_swap_opens_the_bottom_popup_over_the_top_screen() {
        let closed = Advanced {
            layout: Layout::OneScreen,
            ..Advanced::default()
        };
        let shown = |settings: &Advanced| {
            places(settings, 1280, 720, false)
                .into_iter()
                .map(|(_, shown)| shown)
                .collect::<Vec<_>>()
        };
        assert_eq!(shown(&closed), [Shown::Top]);
        assert_eq!(touch(&closed, 1280, 720, 640.0, 600.0, &[]), None);
        let open = Advanced {
            swap_screens: true,
            ..closed.clone()
        };
        // the top screen stays where it was, the bottom one comes up over it
        assert_eq!(shown(&open), [Shown::Top, Shown::Bottom]);
        assert_eq!(
            places(&open, 1280, 720, false)[0],
            places(&closed, 1280, 720, false)[0]
        );
        let (top, bottom) = (
            places(&open, 1280, 720, false)[0].0,
            places(&open, 1280, 720, false)[1].0,
        );
        assert!(bottom.x >= top.x && bottom.x + bottom.width <= top.x + top.width);
        assert!(bottom.y >= top.y && bottom.y + bottom.height <= top.y + top.height);
        assert!(!swapped(&open));
        // a second display still takes the bottom screen, and swap trades them
        let dual = Advanced {
            dual_display: true,
            ..open
        };
        assert_eq!(shown(&display(&dual, false, true)), [Shown::Bottom]);
        assert_eq!(shown(&display(&dual, true, true)), [Shown::Top]);
    }
    #[test]
    fn panels_show_in_one_screen_with_the_popup_closed_and_take_touch_first() {
        let closed = Advanced {
            layout: Layout::OneScreen,
            ..Advanced::default()
        };
        assert_eq!(layout(&closed), ScreenLayout::OneScreen { bottom: false });
        let open = Advanced {
            swap_screens: true,
            ..closed.clone()
        };
        assert_eq!(layout(&open), ScreenLayout::OneScreen { bottom: true });
        // a touch beside the open popup is one that sends it away, a touch on it is not
        assert!(beside_floated_bottom(&open, 1280, 720, 10.0, 10.0));
        assert!(!beside_floated_bottom(&open, 1280, 720, 640.0, 700.0));
        assert!(!beside_floated_bottom(&closed, 1280, 720, 10.0, 10.0));
        // the game's scene decides while the runtime follows it
        let followed = Advanced {
            one_screen_shows: Some(ScreenLayout::SideBySide),
            ..open.clone()
        };
        assert_eq!(layout(&followed), ScreenLayout::SideBySide);
        // a second display takes the bottom screen: the main one is top only there
        let dual = Advanced {
            dual_display: true,
            ..followed.clone()
        };
        assert_eq!(layout(&display(&dual, false, true)), ScreenLayout::TopOnly);
        // a panel over the top screen's middle, cut from the bottom screen's top left quarter
        let panels = [Panel {
            source: [0.0, 0.0, 160.0, 120.0],
            place: [0.25, 0.25, 0.5, 0.5],
        }];
        let top = places(&closed, 1280, 720, false)[0].0;
        let middle = (top.x + top.width / 2.0, top.y + top.height / 2.0);
        assert_eq!(
            touch(&closed, 1280, 720, middle.0, middle.1, &panels),
            Some((80, 60))
        );
        assert_eq!(touch(&closed, 1280, 720, middle.0, middle.1, &[]), None);
        assert_eq!(touch(&closed, 1280, 720, top.x + 1.0, top.y + 1.0, &panels), None);
    }
    #[test]
    fn stretch_fills_display_and_stereo_bottoms_both_accept_touch() {
        let settings = Advanced {
            layout: Layout::TopOnly,
            stretch: true,
            ..Advanced::default()
        };
        let v = places(&settings, 1280, 720, false)[0].0;
        assert_eq!((v.x, v.y, v.width, v.height), (0.0, 0.0, 1280.0, 720.0));
        let settings = Advanced {
            stereo: StereoMode::SideBySide,
            swap_screens: true,
            ..Advanced::default()
        };
        let places = places(&settings, 1280, 720, true);
        assert!(places.iter().any(|(_, s)| *s == Shown::Top));
        assert!(places.iter().any(|(_, s)| *s == Shown::Right));
        assert_eq!(
            places.iter().filter(|(_, s)| *s == Shown::Bottom).count(),
            2
        );
        for (v, shown) in places {
            if shown == Shown::Bottom {
                assert_eq!(
                    touch(
                        &settings,
                        1280,
                        720,
                        v.x + v.width * (160.5 / 320.0),
                        v.y + v.height * (120.5 / 240.0),
                        &[]
                    ),
                    Some((160, 120))
                );
            }
        }
        for (mode, expected) in [
            (Filter::Smooth, ScreenFilter::Smooth),
            (Filter::Sharp, ScreenFilter::Sharp),
            (Filter::Pixels, ScreenFilter::Pixels),
        ] {
            assert_eq!(
                filter(&Advanced {
                    filter: mode,
                    ..Advanced::default()
                }),
                expected
            );
        }
    }
}
