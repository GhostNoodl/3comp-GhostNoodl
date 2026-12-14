"""Generates the 3comp logo: the SVGs next to this script and the app's Android vector drawables.

The mark is three outlined squircle panes in a chain: one 5:3 (the 3DS top
screen) and two 4:3 (bottom screens) of the same height, each overlapping
the next at a corner. Only paths, linear/radial gradients and opacity are
used, because Android vectors have no filters or masks.

The README banner is the icon beside the app's name in the app's own font,
its letters as outlines (an SVG shown as an image can't load a font).

Run it after changing the design; its outputs are committed.
Needs the fontTools package (pip install fonttools).
"""
import math
from fractions import Fraction
from pathlib import Path

from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

BRANDING_DIR = Path(__file__).resolve().parent
EXALT_DIR = BRANDING_DIR.parent / "android" / "exalt"
DRAWABLE_DIR = EXALT_DIR / "res" / "drawable"
# The weight the app sets its name in (Glass.brand, the splash).
NAME_FONT = EXALT_DIR / "assets" / "fonts" / "CalSansTextUI-SemiBold.ttf"

MARK_PADDING = 12
ICON_SIZE = 1024
# The icon SVG is the visible icon area (what a launcher mask crops). The
# mark's diagonal stays inside this circle so a circular mask never clips it.
ICON_SAFE_DIAMETER = ICON_SIZE * 0.78
ADAPTIVE_CANVAS_DP = 108
# Launchers may crop an adaptive icon to this centred circle.
ADAPTIVE_SAFE_DIAMETER_DP = 66

SUPERELLIPSE_EXPONENT = 4.0
POINTS_PER_CORNER = 20
OUTLINE_WIDTH = 22
CORNER_EXTENT = 46
EDGE_HIGHLIGHT_WIDTH = 3
GLASS_FILL_OPACITY = 0.2
SHADOW_OFFSET_Y = 5
SHADOW_COLOR = "#061033"
SHADOW_OPACITY = 0.25
# (offset, opacity) of the white highlight along each outline's outer edge, top to bottom.
EDGE_HIGHLIGHT_STOPS = [(0, 0.9), (0.5, 0.1), (1, 0.25)]

BACKGROUND_TOP = "#22348A"
BACKGROUND_BOTTOM = "#090D2B"
GLOW_COLOR = "#5C9DFF"
GLOW_OPACITY = 0.55
GLOW_CENTER = (0.5, 0.3)
GLOW_RADIUS = 0.6

APP_NAME = "3comp"
BANNER_WIDTH, BANNER_HEIGHT = 1600, 400
BANNER_CORNER = 56
BANNER_ICON_SIZE = 248
BANNER_NAME_GAP = 64
# The name's height above its baseline, as a share of the icon's.
BANNER_NAME_SHARE = 0.62
# The picker's dark ground (Glass.Look.DARK), so the icon's own navy stands out on it.
BANNER_GROUND = ("#0B1330", "#050916")
BANNER_GLOW_OPACITY = 0.42
BANNER_GLOW_RADIUS = 0.45 * BANNER_WIDTH
BANNER_ICON_CORNER = 0.42 * ICON_SIZE
BANNER_ICON_EDGE_WIDTH, BANNER_ICON_EDGE_OPACITY = 8, 0.22

# name, x, y, outer width, outer height, required ratio. Back to front.
PANES = [
    ("top", 0, 0, 300, 180, Fraction(5, 3)),
    ("right", 180, 92, 240, 180, Fraction(4, 3)),
    ("bottom", 62, 210, 240, 180, Fraction(4, 3)),
]
PANE_COLORS = {
    "top": ("#5BB4FF", "#2A6BF0"),
    "right": ("#B5E9FF", "#57B4F4"),
    "bottom": ("#FFFFFF", "#CFE3F8"),
}
for _name, _x, _y, _width, _height, _ratio in PANES:
    assert Fraction(_width, _height) == _ratio, f"{_name}: {_width}x{_height} is not {_ratio}"

MARK_WIDTH = max(x + w for _n, x, _y, w, _h, _r in PANES) + 2 * MARK_PADDING
MARK_HEIGHT = max(y + h for _n, _x, y, _w, h, _r in PANES) + SHADOW_OFFSET_Y + 2 * MARK_PADDING


def squircle_path(x, y, width, height, extent):
    """Rounded rectangle whose corners are superellipse quarters.

    Curvature is zero where each corner meets its straight edge, so the
    outline has no visible join (unlike a circular-arc corner).
    """
    corner_centers = [
        (x + width - extent, y + extent, -90),
        (x + width - extent, y + height - extent, 0),
        (x + extent, y + height - extent, 90),
        (x + extent, y + extent, 180),
    ]
    power = 2.0 / SUPERELLIPSE_EXPONENT
    points = []
    for center_x, center_y, start_deg in corner_centers:
        for step in range(POINTS_PER_CORNER + 1):
            angle = math.radians(start_deg + 90.0 * step / POINTS_PER_CORNER)
            cos_a, sin_a = math.cos(angle), math.sin(angle)
            px = center_x + extent * math.copysign(abs(cos_a) ** power, cos_a)
            py = center_y + extent * math.copysign(abs(sin_a) ** power, sin_a)
            points.append(f"{px:.2f} {py:.2f}")
    return "M" + " L".join(points) + " Z"


def inset_squircle(x, y, width, height, inset):
    return squircle_path(
        x + inset, y + inset, width - 2 * inset, height - 2 * inset, CORNER_EXTENT - inset
    )


def outline_path(x, y, width, height):
    """The outline's centre line: it is drawn inside the pane so its outer edge keeps the exact ratio."""
    return inset_squircle(x, y, width, height, OUTLINE_WIDTH / 2)


def highlight_path(x, y, width, height):
    return inset_squircle(x, y, width, height, EDGE_HIGHLIGHT_WIDTH / 2)


def scale_into_circle(diameter):
    return diameter / math.hypot(MARK_WIDTH, MARK_HEIGHT)


# ---- SVG ----

def svg_mark_defs():
    defs = []
    for name, _x, y, _w, height, _r in PANES:
        light, dark = PANE_COLORS[name]
        span = f'gradientUnits="userSpaceOnUse" x1="0" y1="{y}" x2="0" y2="{y + height}"'
        defs.append(
            f'<linearGradient id="fill-{name}" {span}>'
            f'<stop offset="0" stop-color="{light}"/><stop offset="1" stop-color="{dark}"/>'
            f"</linearGradient>"
        )
        stops = "".join(
            f'<stop offset="{offset}" stop-color="#FFFFFF" stop-opacity="{opacity}"/>'
            for offset, opacity in EDGE_HIGHLIGHT_STOPS
        )
        defs.append(f'<linearGradient id="edge-{name}" {span}>{stops}</linearGradient>')
    return "".join(defs)


def svg_mark_body():
    parts = [f'<g transform="translate({MARK_PADDING} {MARK_PADDING})">']
    for name, x, y, width, height, _ratio in PANES:
        outline = outline_path(x, y, width, height)
        parts.append(
            f'<path d="{outline}" transform="translate(0 {SHADOW_OFFSET_Y})" fill="none" '
            f'stroke="{SHADOW_COLOR}" stroke-opacity="{SHADOW_OPACITY}" stroke-width="{OUTLINE_WIDTH}"/>'
            f'<path d="{outline}" fill="url(#fill-{name})" fill-opacity="{GLASS_FILL_OPACITY}" '
            f'stroke="url(#fill-{name})" stroke-width="{OUTLINE_WIDTH}"/>'
            f'<path d="{highlight_path(x, y, width, height)}" fill="none" stroke="url(#edge-{name})" '
            f'stroke-width="{EDGE_HIGHLIGHT_WIDTH}"/>'
        )
    parts.append("</g>")
    return "".join(parts)


def svg_mark():
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {MARK_WIDTH} {MARK_HEIGHT}">'
        f"<defs>{svg_mark_defs()}</defs>{svg_mark_body()}</svg>\n"
    )


def svg_icon_defs():
    return (
        '<linearGradient id="bg" x1="0" y1="0" x2="0" y2="1">'
        f'<stop offset="0" stop-color="{BACKGROUND_TOP}"/><stop offset="1" stop-color="{BACKGROUND_BOTTOM}"/>'
        "</linearGradient>"
        f'<radialGradient id="glow" cx="{GLOW_CENTER[0]}" cy="{GLOW_CENTER[1]}" r="{GLOW_RADIUS}">'
        f'<stop offset="0" stop-color="{GLOW_COLOR}" stop-opacity="{GLOW_OPACITY}"/>'
        f'<stop offset="1" stop-color="{GLOW_COLOR}" stop-opacity="0"/>'
        "</radialGradient>"
        f"{svg_mark_defs()}"
    )


def svg_icon_body():
    scale = scale_into_circle(ICON_SAFE_DIAMETER)
    offset_x = (ICON_SIZE - MARK_WIDTH * scale) / 2
    offset_y = (ICON_SIZE - MARK_HEIGHT * scale) / 2
    return (
        f'<g id="background"><rect width="{ICON_SIZE}" height="{ICON_SIZE}" fill="url(#bg)"/>'
        f'<rect width="{ICON_SIZE}" height="{ICON_SIZE}" fill="url(#glow)"/></g>'
        f'<g id="foreground" transform="translate({offset_x:.2f} {offset_y:.2f}) scale({scale:.4f})">'
        f"{svg_mark_body()}</g>"
    )


def svg_icon():
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {ICON_SIZE} {ICON_SIZE}">'
        f"<defs>{svg_icon_defs()}</defs>{svg_icon_body()}</svg>\n"
    )


class NameOutline:
    """The app's name in the app's font, as one path in font units (y up), and its bounds."""

    def __init__(self):
        font = TTFont(NAME_FONT)
        glyphs, names = font.getGlyphSet(), font.getBestCmap()
        path, bounds = SVGPathPen(glyphs), BoundsPen(glyphs)
        x = 0
        for letter in APP_NAME:
            glyph = glyphs[names[ord(letter)]]
            for pen in (path, bounds):
                glyph.draw(TransformPen(pen, (1, 0, 0, 1, x, 0)))
            x += glyph.width
        self.path = path.getCommands()
        self.left, _bottom, self.right, self.top = bounds.bounds


def svg_banner():
    name = NameOutline()
    name_scale = BANNER_ICON_SIZE * BANNER_NAME_SHARE / name.top
    name_width = (name.right - name.left) * name_scale
    icon_x = (BANNER_WIDTH - BANNER_ICON_SIZE - BANNER_NAME_GAP - name_width) / 2
    icon_y = (BANNER_HEIGHT - BANNER_ICON_SIZE) / 2
    name_x = icon_x + BANNER_ICON_SIZE + BANNER_NAME_GAP - name.left * name_scale
    baseline = (BANNER_HEIGHT + name.top * name_scale) / 2
    icon_shape = squircle_path(0, 0, ICON_SIZE, ICON_SIZE, BANNER_ICON_CORNER)
    glow = PANE_COLORS["top"][1]
    ground_top, ground_bottom = BANNER_GROUND
    defs = svg_icon_defs() + (
        '<linearGradient id="ground" x1="0" y1="0" x2="0" y2="1">'
        f'<stop offset="0" stop-color="{ground_top}"/><stop offset="1" stop-color="{ground_bottom}"/>'
        "</linearGradient>"
        f'<radialGradient id="ground-glow" gradientUnits="userSpaceOnUse" cx="{icon_x + BANNER_ICON_SIZE / 2:.2f}" '
        f'cy="{BANNER_HEIGHT / 2}" r="{BANNER_GLOW_RADIUS:.0f}">'
        f'<stop offset="0" stop-color="{glow}" stop-opacity="{BANNER_GLOW_OPACITY}"/>'
        f'<stop offset="1" stop-color="{glow}" stop-opacity="0"/>'
        "</radialGradient>"
        f'<clipPath id="icon-shape"><path d="{icon_shape}"/></clipPath>'
    )
    ground = f'<rect width="{BANNER_WIDTH}" height="{BANNER_HEIGHT}" rx="{BANNER_CORNER}" fill='
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {BANNER_WIDTH} {BANNER_HEIGHT}">'
        f"<title>{APP_NAME}</title><defs>{defs}</defs>"
        f'{ground}"url(#ground)"/>{ground}"url(#ground-glow)"/>'
        f'<g transform="translate({icon_x:.2f} {icon_y:.2f}) scale({BANNER_ICON_SIZE / ICON_SIZE:.5f})">'
        f'<g clip-path="url(#icon-shape)">{svg_icon_body()}</g>'
        f'<path d="{icon_shape}" fill="none" stroke="#FFFFFF" stroke-opacity="{BANNER_ICON_EDGE_OPACITY}" '
        f'stroke-width="{BANNER_ICON_EDGE_WIDTH}"/></g>'
        f'<path d="{name.path}" fill="#FFFFFF" '
        f'transform="translate({name_x:.2f} {baseline:.2f}) scale({name_scale:.5f} {-name_scale:.5f})"/></svg>\n'
    )


# ---- Android vector drawables ----

def argb(rgb, opacity=1.0):
    return f"#{round(opacity * 255):02X}{rgb[1:]}"


def vector(comment, width, height, body):
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        f"<!-- {comment} Generated by branding/make_3comp_logo.py: edit that, not this file. -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    xmlns:aapt="http://schemas.android.com/aapt"\n'
        f'    android:width="{width}dp" android:height="{height}dp" '
        f'android:viewportWidth="{width}" android:viewportHeight="{height}">\n'
        f"{body}</vector>\n"
    )


def gradient_attr(attribute, geometry, stops):
    items = "".join(
        f'<item android:offset="{offset}" android:color="{color}"/>' for offset, color in stops
    )
    return (
        f'<aapt:attr name="android:{attribute}"><gradient {geometry}>{items}</gradient></aapt:attr>'
    )


def vertical_gradient(attribute, y, height, stops):
    geometry = (
        f'android:type="linear" android:startX="0" android:startY="{y}" '
        f'android:endX="0" android:endY="{y + height}"'
    )
    return gradient_attr(attribute, geometry, stops)


def vector_mark_group(transform):
    """The mark's paths, in a group carrying the given transform attributes on top of the mark's padding."""
    parts = [f"    <group {transform}>\n"]
    for name, x, y, width, height, _ratio in PANES:
        light, dark = PANE_COLORS[name]
        fill_stops = [(0, argb(light)), (1, argb(dark))]
        edge_stops = [(offset, argb("#FFFFFF", opacity)) for offset, opacity in EDGE_HIGHLIGHT_STOPS]
        outline = outline_path(x, y, width, height)
        parts.append(
            f'        <group android:translateY="{SHADOW_OFFSET_Y}"><path android:pathData="{outline}" '
            f'android:strokeColor="{argb(SHADOW_COLOR, SHADOW_OPACITY)}" android:strokeWidth="{OUTLINE_WIDTH}"/></group>\n'
            f'        <path android:pathData="{outline}" android:fillAlpha="{GLASS_FILL_OPACITY}" '
            f'android:strokeWidth="{OUTLINE_WIDTH}">'
            f'{vertical_gradient("fillColor", y, height, fill_stops)}'
            f'{vertical_gradient("strokeColor", y, height, fill_stops)}</path>\n'
            f'        <path android:pathData="{highlight_path(x, y, width, height)}" '
            f'android:strokeWidth="{EDGE_HIGHLIGHT_WIDTH}">'
            f'{vertical_gradient("strokeColor", y, height, edge_stops)}</path>\n'
        )
    parts.append("    </group>\n")
    return "".join(parts)


def adaptive_transform():
    scale = scale_into_circle(ADAPTIVE_SAFE_DIAMETER_DP)
    offset_x = (ADAPTIVE_CANVAS_DP - MARK_WIDTH * scale) / 2 + MARK_PADDING * scale
    offset_y = (ADAPTIVE_CANVAS_DP - MARK_HEIGHT * scale) / 2 + MARK_PADDING * scale
    return (
        f'android:translateX="{offset_x:.3f}" android:translateY="{offset_y:.3f}" '
        f'android:scaleX="{scale:.5f}" android:scaleY="{scale:.5f}"'
    )


def vector_mark():
    transform = f'android:translateX="{MARK_PADDING}" android:translateY="{MARK_PADDING}"'
    return vector(
        "The 3comp mark on clear ground, shown beside the app's name.",
        MARK_WIDTH, MARK_HEIGHT, vector_mark_group(transform),
    )


def vector_foreground():
    return vector(
        "3comp launcher foreground: the mark, its diagonal inside the adaptive icon's 66dp safe circle.",
        ADAPTIVE_CANVAS_DP, ADAPTIVE_CANVAS_DP, vector_mark_group(adaptive_transform()),
    )


def vector_monochrome():
    outlines = "".join(
        f'        <path android:pathData="{outline_path(x, y, width, height)}" '
        f'android:strokeColor="#FFFFFFFF" android:strokeWidth="{OUTLINE_WIDTH}"/>\n'
        for _name, x, y, width, height, _ratio in PANES
    )
    return vector(
        "3comp themed-icon layer: the mark's three outlines in one colour (the launcher tints it).",
        ADAPTIVE_CANVAS_DP, ADAPTIVE_CANVAS_DP,
        f"    <group {adaptive_transform()}>\n{outlines}    </group>\n",
    )


def vector_background():
    size = ADAPTIVE_CANVAS_DP
    square = f"M0,0 L{size},0 L{size},{size} L0,{size} Z"
    linear = gradient_attr(
        "fillColor",
        f'android:type="linear" android:startX="0" android:startY="0" android:endX="0" android:endY="{size}"',
        [(0, argb(BACKGROUND_TOP)), (1, argb(BACKGROUND_BOTTOM))],
    )
    glow = gradient_attr(
        "fillColor",
        f'android:type="radial" android:centerX="{GLOW_CENTER[0] * size}" android:centerY="{GLOW_CENTER[1] * size}" '
        f'android:gradientRadius="{GLOW_RADIUS * size}"',
        [(0, argb(GLOW_COLOR, GLOW_OPACITY)), (1, argb(GLOW_COLOR, 0))],
    )
    return vector(
        "3comp launcher background: navy with a soft blue glow.",
        size, size,
        f'    <path android:pathData="{square}">{linear}</path>\n'
        f'    <path android:pathData="{square}">{glow}</path>\n',
    )


def main():
    outputs = {
        BRANDING_DIR / "3comp-mark.svg": svg_mark(),
        BRANDING_DIR / "3comp-icon.svg": svg_icon(),
        BRANDING_DIR / "3comp-banner.svg": svg_banner(),
        DRAWABLE_DIR / "exalt_mark.xml": vector_mark(),
        DRAWABLE_DIR / "exalt_foreground.xml": vector_foreground(),
        DRAWABLE_DIR / "exalt_monochrome.xml": vector_monochrome(),
        DRAWABLE_DIR / "exalt_background.xml": vector_background(),
    }
    if not DRAWABLE_DIR.is_dir():
        raise SystemExit(f"Android drawable folder not found: {DRAWABLE_DIR}")
    for path, text in outputs.items():
        path.write_text(text, encoding="utf-8")


if __name__ == "__main__":
    main()
