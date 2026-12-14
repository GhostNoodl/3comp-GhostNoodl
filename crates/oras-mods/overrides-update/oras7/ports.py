#!/usr/bin/env python3
"""Generate the ORAS 1.4 overrides from the ORAS rev3 source."""

from pathlib import Path
import re


HERE = Path(__file__).resolve().parent
CRATE = HERE.parents[1]
SOURCE = CRATE / "overrides/native60.c"

PORTS = {
    "as": (
        ("0x0010E354", "0x0010E34C"),  # Main loop, 32/32 and same loop fields.
        ("0x0012AC18", "0x0012ADA8"),  # Layout update return, 32/32 and preceding BL.
        ("0x0014BB44", "0x0014BB7C"),  # Layout draw return, 32/32 and preceding BL.
        ("0x0014BF6C", "0x0014BFA4"),  # Layout draw return, 28/32, preceding BL, body compared by hand.
        ("0x0014BF90", "0x0014BFC8"),  # Fade draw, 19/32, body and all three jump tables compared by hand.
        ("0x0014D618", "0x0014D650"),  # Layout animation, 32/32 and all four callers.
        ("0x002E7FC0", "0x002E81AC"),  # Particle move, 32/32.
        ("0x002FD980", "0x002FDB6C"),  # Node animation step, 32/32.
        ("0x00305628", "0x00305824"),  # Group animation, 32/32.
        ("0x00371D10", "0x00371F9C"),  # Battle layout update return, 32/32 and preceding BL.
        ("0x0037797C", "0x00377C08"),  # View-from-place entry, 32/32 and view vtable +0x48.
        ("0x00377984", "0x00377C10"),  # View matrices entry, 32/32.
        ("0x0037AF1C", "0x0037B1A8"),  # View update, 32/32.
        ("0x3820F4", "0x382380"),      # Animation slots tail destination in comment, 32/32.
        ("0x0038D29C", "0x0038D528"),  # Scene view, 32/32.
        ("0x38D2EC", "0x38D578"),      # Scene-view continuation in comment, 32/32.
        ("0x00392734", "0x003929C0"),  # Scene group, 32/32.
        ("0x00393250", "0x003934DC"),  # View position, 32/32 and view vtable +0x34.
        ("0x003932A4", "0x00393530"),  # View target, 31/32, body and pool compared by hand.
        ("0x00397490", "0x0039771C"),  # Model world transform, 32/32.
        ("0x00397AD8", "0x00397D64"),  # Model slots animation, 32/32.
        ("0x00398CB4", "0x00398F40"),  # Bone position, 32/32.
        ("0x0039FAC0", "0x0039FD4C"),  # Node frame setter, 29/32, body and table slot compared by hand.
        ("0x003AE5F4", "0x003AE880"),  # Animation step, 32/32 and same evaluator paths.
        ("0x003BEA8C", "0x003BED84"),  # First bone-copy return, 32/32 tied, same six mapped BLs.
        ("0x003BED34", "0x003BF02C"),  # Last bone-copy return, 32/32 and end of those six BLs.
        ("0x0048D878", "0x0048DA7C"),  # Camera push, 32/32.
        ("0x0049116C", "0x00491370"),  # Camera aim, 32/32.
        ("0x004CFE50", "0x004D0054"),  # Matrix copy, 32/32 and all six selected bone-copy BLs.
        ("0x0054EA0C", "0x0054EC14"),  # Short evaluator, 32/32 tied, mapped animation-step BL at 0x3AE8E4.
        ("0x005DD8AC", "0x005DDA9C"),  # View vtable, three mapped literal pools and mapped slots.
        ("0x5DDFC4", "0x5DE1B4"),      # Node-frame vtable slot in comment, contains the mapped setter.
    ),
    "or": (
        ("0x0010E354", "0x0010E34C"),  # Main loop, 32/32 and same loop fields.
        ("0x0012AC18", "0x0012ADA8"),  # Layout update return, 32/32 and preceding BL.
        ("0x0014BB44", "0x0014BB7C"),  # Layout draw return, 32/32 and preceding BL.
        ("0x0014BF6C", "0x0014BFA4"),  # Layout draw return, 28/32, preceding BL, body compared by hand.
        ("0x0014BF90", "0x0014BFC8"),  # Fade draw, 19/32, all 39 jump-table words verified.
        ("0x0014D618", "0x0014D650"),  # Layout animation, 32/32 and all four callers.
        ("0x002E7FC0", "0x002E81AC"),  # Particle move, 32/32.
        ("0x002FD980", "0x002FDB6C"),  # Node animation step, 32/32.
        ("0x00305628", "0x00305824"),  # Group animation, 32/32.
        ("0x00371D10", "0x00371F9C"),  # Battle layout update return, 32/32 and preceding BL.
        ("0x0037797C", "0x00377C08"),  # View-from-place entry, 32/32 and view vtable +0x48.
        ("0x00377984", "0x00377C10"),  # View matrices entry, 32/32.
        ("0x0037AF1C", "0x0037B1A8"),  # View update, 32/32.
        ("0x3820F4", "0x382380"),      # Animation slots tail destination in comment, 32/32.
        ("0x0038D29C", "0x0038D528"),  # Scene view, 32/32.
        ("0x38D2EC", "0x38D578"),      # Scene-view continuation in comment, 32/32.
        ("0x00392734", "0x003929C0"),  # Scene group, 32/32.
        ("0x00393250", "0x003934DC"),  # View position, 32/32 and view vtable +0x34.
        ("0x003932A4", "0x00393530"),  # View target, 31/32, unchanged body and relocated pool.
        ("0x00397490", "0x0039771C"),  # Model world transform, 32/32.
        ("0x00397AD8", "0x00397D64"),  # Model slots animation, 32/32.
        ("0x00398CB4", "0x00398F40"),  # Bone position, 32/32.
        ("0x0039FAC0", "0x0039FD4C"),  # Node frame setter, 29/32, relocated jump table and verified vtable slot.
        ("0x003AE5F4", "0x003AE880"),  # Animation step, 32/32 and same evaluator paths.
        ("0x003BEA8C", "0x003BED84"),  # First bone-copy return, 32/32 tied, the first of six mapped BLs.
        ("0x003BED34", "0x003BF02C"),  # Last bone-copy return, 32/32 and the last of those six BLs.
        ("0x0048D880", "0x0048DA84"),  # Camera push, 32/32.
        ("0x00491174", "0x00491378"),  # Camera aim, 32/32.
        ("0x004CFE58", "0x004D005C"),  # Matrix copy, 32/32 and all six selected bone-copy BLs.
        ("0x0054EA14", "0x0054EC1C"),  # Short evaluator, 32/32 tied, mapped animation-step BL at 0x3AE8E4.
        ("0x005DD8AC", "0x005DDA9C"),  # View vtable, three mapped literal pools and mapped slots.
        ("0x5DDFC4", "0x5DE1B4"),      # Node-frame vtable slot in comment, contains the mapped setter.
    ),
}


def replace_required(source, replacements, build):
    for old, new in replacements:
        if old not in source:
            raise ValueError(f"{build}: native60.c no longer uses {old!r}")
        source = source.replace(old, new)
    return source


def ruby_cartridge(source):
    # Use the same four cartridge deltas as oras-mods::overrides.
    rust = (CRATE / "src/lib.rs").read_text(encoding="utf-8")
    table = re.search(r"const OMEGA_RUBY_MOVED:[^\n]+\n(.*?)\n\];", rust, re.S)
    if table is None:
        raise ValueError("Cannot locate OMEGA_RUBY_MOVED in src/lib.rs")
    rows = re.findall(r'^\s*\("(0x[0-9A-F]{8})", "(0x[0-9A-F]{8})"\),', table[1], re.M)
    if len(rows) != len(table[1].splitlines()):
        raise ValueError("Cannot read every OMEGA_RUBY_MOVED replacement")
    return replace_required(source, rows, "or rev3")


def main():
    source = SOURCE.read_text(encoding="utf-8")
    for build, replacements in PORTS.items():
        cartridge = ruby_cartridge(source) if build == "or" else source
        port = replace_required(cartridge, replacements, f"{build} update 7")
        title = {"as": "Alpha Sapphire", "or": "Omega Ruby"}[build]
        header = (
            f"/* Generated by ports.py from overrides/native60.c for {title} 1.4 (update 7). */\n"
        )
        intro_end = port.index(" *\n * What the game does")
        port = f"/* Native 60 fps at the game's own speed, {title} USA update 7.\n" + port[intro_end:]
        destination = HERE / build / SOURCE.name
        destination.parent.mkdir(exist_ok=True)
        destination.write_text(header + port, encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
