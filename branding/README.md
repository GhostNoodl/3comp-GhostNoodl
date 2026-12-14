# Zakuroishi branding

`zakuroishi.svg` is the user-supplied logo. The Android `brand_logo.xml` vector
preserves the corrected logo's 22 colored paths, black canvas, CSS fill rules
and 30480×30480 view box. SVG metadata is not
executed or included in Android resources.

The launcher uses an adaptive icon with the artwork inset by one sixth on each
edge. Its foreground omits only the SVG's black canvas, using a matching black
adaptive background under circular and rounded masks. The
library header uses the full original logo. Both Windows and container APK builds
compile these standard Android resources.

The visible app name is Zakuroishi. Package `io.github.zakuro.android`, JNI names,
deep links, frontend reference identifiers, backup formats and existing export
folder names stay stable so upgrades retain installed games and saves. Credits
to the upstream Zakuro project retain its original name.

## EmblemDS

`emblemds-banner.svg` (EmblemDS's README banner, 1600×400) and `emblemds-icon.svg` (a 512×512 icon) are the EmblemDS logo:
an ember on a heraldic shield. The lettering is Noto Serif Bold (SIL Open Font License), converted to outlines, so the
SVGs need no font. `docs/screenshots/emblemds-banner.png` and `emblemds-icon.png` are renders of them reduced to 256
colours. The app no longer uses it: its launcher icon is the 3comp mark below.

## 3comp

`make_3comp_logo.py` draws the 3comp logo and writes every copy of it: `3comp-mark.svg` (the mark on clear ground),
`3comp-icon.svg` (the mark on its navy background), `3comp-banner.svg` (the README banner, 1600×400: the icon beside the
name, its letters outlined from the app's Cal Sans Text UI, so the SVG needs no font) and the app's vectors
`android/exalt/res/drawable/exalt_mark.xml` (beside the app's name), `exalt_foreground.xml`, `exalt_background.xml` and `exalt_monochrome.xml` (the launcher icon).
The mark is three outlined panes, one 5:3 and two 4:3 of the same height, as the 3DS's screens. Change the script and
run it (it needs the `fonttools` package); don't edit its outputs.
