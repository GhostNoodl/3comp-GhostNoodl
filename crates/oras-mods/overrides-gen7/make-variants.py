#!/usr/bin/env python3
"""make-variants.py: writes um/native60.c and sm/native60.c from us/native60.c, the one hand-edited source.

The four Gen 7 games run the same code at other addresses: Ultra Moon is Ultra Sun's code with what lies past
0x3D0000 moved by a few bytes, and Sun and Moon share one executable layout. Each address of Ultra Sun's
that native60.c names is listed here with where the same function is in the other two layouts. Every pair was
found by matching 32 words from the address (branch targets and pc-relative offsets masked) in the other
code.bin: .scratch/gen67/gen7-60/map_addrs.py, scores in report.md. The structure offsets the overrides read were
checked by hand against the disassembly of each layout (report.md).

Run it after every change to us/native60.c: python make-variants.py (from any folder).
"""
import re
from pathlib import Path

HERE = Path(__file__).resolve().parent

# Ultra Sun -> (Ultra Moon, Sun and Moon)
ADDRESSES = {
    0x00328130: (0x00328130, 0x0031FF54),  # the application's loop body
    0x00400FA4: (0x00400FA8, 0x003EEC94),  # GameManager draw
    0x00401710: (0x00401714, 0x003EF408),  # GameManager vsync wait
    0x00400EF4: (0x00400EF8, 0x003EEBE4),  # GameManager swap
    0x004064BC: (0x004064C0, 0x003F3B28),  # GameSys::GameProc::PreDrawFunc (bx lr), the trampoline
    0x0032BADC: (0x0032BADC, 0x003235B8),  # SceneGraphManager::TraverseModelFast()
    0x0032BA34: (0x0032BA34, 0x00323510),  # SceneGraphManager::TraverseModelFast(DagNode*)
    0x0032BC20: (0x0032BC20, 0x003236FC),  # SceneGraphManager::TraverseModelFastFromChild(DagNode*)
    0x0032C630: (0x0032C630, 0x00323EA8),  # a node's world matrix
    0x004BFB44: (0x004BFB4C, 0x004A3818),  # BaseCamera::GetViewMatrix
    0x0033F098: (0x0033F098, 0x00336910),  # SceneRenderPath::SetCamera
    0x003D40BC: (0x003D40C0, 0x003C27AC),  # a screen fade's Update (FadeManager::Update's vtable call)
    0x00318E34: (0x00318E34, 0x003115D4),  # G2DUtil::SetVtxColorElementOfPicturePane
    0x002A9170: (0x002A9170, 0x002A79A8),  # nw::lyt::Picture::SetVtxColor
    0x00359438: (0x00359438, 0x00350CD8),  # gfl2::lyt::LytWk update
    0x002F0B8C: (0x002F0B8C, 0x002E9CCC),  # app::tool::MenuCursor::Update
    0x002F0B84: (0x002F0B84, 0x002E9CC4),  # NetAppLib::UI::NetAppMenuCursor::Update
    0x0000F1D0: (0x0000F1D0, 0x0000EC3C),  # SequencePlayer.cro: a sequence demo's camera update (an offset in the module)
}

TITLES = {
    "um": "Ultra Moon USA cartridge rev0 (00040000001B5100), generated from us/native60.c by make-variants.py",
    "sm": "Sun and Moon USA cartridge rev0 (0004000000164800 / 0004000000175E00), generated from us/native60.c by make-variants.py",
}


def main():
    source = (HERE / "us/native60.c").read_text()
    for index, variant in enumerate(("um", "sm")):
        def moved(match):
            value = int(match.group(1), 16)
            if value not in ADDRESSES:
                return match.group(0)
            return f"0x{ADDRESSES[value][index]:08X}"
        text = re.sub(r"0x(00[0-9A-Fa-f]{6})(?![0-9A-Fa-f])", moved, source)
        text = f"/* {TITLES[variant]}: do not edit. Addresses written short in the comments are Ultra Sun's. */\n" + text
        # every address of a function must have been moved; anything else left of US's code range is a fault
        left = sorted({m for m in re.findall(r"RECOMP_(?:OVERRIDE|ORIGINAL)\(0x([0-9A-F]{8})\)", source)} - {f"{a:08X}" for a in ADDRESSES})
        if left:
            raise SystemExit(f"addresses with no match for {variant}: {left}")
        (HERE / variant).mkdir(exist_ok=True)
        (HERE / variant / "native60.c").write_text(text)
        print(f"wrote {variant}/native60.c")


if __name__ == "__main__":
    main()
