#!/usr/bin/env python3
"""Turns the owner's menu music and sound files into the FLAC files the picker bundles.

    python encode-menu-audio.py <folder with the .wav tracks and .mp3 sounds> [output folder]

The output (default: android/exalt/assets/menu_music, committed and bundled whole by the build) is read by MenuMusic and MenuSounds. FLAC is
lossless, so a track keeps its exact length: the picker loops it sample for sample. The sounds lose the silence that
MP3 puts before and after them, which would delay each click.
Needs the soundfile package (pip install soundfile).
"""
import sys
from pathlib import Path

import numpy as np
import soundfile

TRACKS = 2
# the file name (without .mp3) of each sound, as the picker names it (MenuSounds.Sound)
SOUNDS = ("ui_click", "ui_back_cxl", "splash", "sel_settings", "hover", "change_page")
# MP3's decoder delay and padding are silence: anything under this share of the peak is dropped at either end
SILENCE_SHARE = 0.015


def trimmed(samples):
    level = np.abs(samples.astype(np.int32)).max(axis=1)
    loud = np.nonzero(level > level.max() * SILENCE_SHARE)[0]
    if len(loud) == 0:
        raise ValueError("the sound is silent")
    return samples[loud[0]:loud[-1] + 1]


def write_flac(samples, rate, path):
    soundfile.write(path, samples, rate, format="FLAC", subtype="PCM_16")
    written, _ = soundfile.read(path, dtype="int16", always_2d=True)
    if not np.array_equal(written, samples):
        raise ValueError(f"{path} does not decode to the samples it was made from")
    print(f"{path.name}: {len(samples)} frames at {rate} Hz, {path.stat().st_size} bytes")


def main():
    if len(sys.argv) not in (2, 3):
        sys.exit(__doc__)
    source = Path(sys.argv[1])
    out = Path(sys.argv[2]) if len(sys.argv) == 3 else Path(__file__).resolve().parent / "assets" / "menu_music"
    out.mkdir(parents=True, exist_ok=True)
    tracks = sorted(source.glob("*.wav"))
    if len(tracks) != TRACKS:
        sys.exit(f"{source} has {len(tracks)} .wav tracks ({[t.name for t in tracks]}), expected {TRACKS}")
    for number, track in enumerate(tracks, 1):
        samples, rate = soundfile.read(track, dtype="int16", always_2d=True)
        write_flac(samples, rate, out / f"track{number}.flac")
    for name in SOUNDS:
        samples, rate = soundfile.read(source / f"{name}.mp3", dtype="int16", always_2d=True)
        write_flac(trimmed(samples), rate, out / f"{name}.flac")


if __name__ == "__main__":
    main()
