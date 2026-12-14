#!/usr/bin/env python3
"""Makes android/third_party/cia3ds, the source of libcia3ds.so (README).

That source carries 3DS keys, so it is not in this repository: this fetches cia3ds-android at a pinned commit,
moves its AES keys into a local key table, applies our changes and puts the result in that git-ignored folder.
build-windows.ps1 runs it; it does nothing while the folder is up to date.
"""
import hashlib
import os
import shutil
import stat
import subprocess
import sys
from pathlib import Path

URL = "https://github.com/Hinoaaaaaf212/cia3ds-android.git"
COMMIT = "bd34fc356f84fc655aa3b79964027b8f8eeeee99"

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
FOLDER = REPO / "android/third_party/cia3ds"
CHECKOUT = REPO / "build/cia3ds-android"
PATCH = HERE / "cia3ds.patch"
KEY_TOOL = HERE / "tools/cia3ds_keys.py"
# copied into the folder as they are
ADDED = ["keys/cia3ds_keys.c", "keys/cia3ds_keys.h", "tools/cia3ds_keys.py"]
# what the folder was made from; a folder without it was not made by this script
STAMP = FOLDER / "made-by-fetch.txt"


def inputs_digest():
    digest = hashlib.sha256()
    for path in [Path(__file__).resolve(), PATCH, *(HERE / name for name in ADDED)]:
        digest.update(path.read_bytes().replace(b"\r\n", b"\n"))
    return digest.hexdigest()


def run(*command):
    result = subprocess.run([str(part) for part in command])
    if result.returncode:
        raise SystemExit(f"{' '.join(map(str, command))} failed with exit {result.returncode}")


def remove_tree(path):
    def make_writable(function, name, _):  # git's object files are read-only, which stops a delete on Windows
        os.chmod(name, stat.S_IWRITE)
        function(name)
    if path.exists():
        shutil.rmtree(path, onerror=make_writable)


def make_folder(stamp):
    remove_tree(CHECKOUT)
    run("git", "init", "--quiet", CHECKOUT)
    git = ["git", "-C", CHECKOUT, "-c", "core.autocrlf=false", "-c", "core.longpaths=true"]
    run(*git, "fetch", "--quiet", "--depth", "1", URL, COMMIT)
    run(*git, "-c", "advice.detachedHead=false", "checkout", "--quiet", COMMIT)
    native = CHECKOUT / "native"
    # -I: the checkout is someone else's code, and nothing in it may be imported
    run(sys.executable, "-I", KEY_TOOL, "extract", CHECKOUT, native / "keys.local.txt")
    run(sys.executable, "-I", KEY_TOOL, "strip", CHECKOUT)
    run(*git, "apply", "--whitespace=nowarn", PATCH)
    for name in ADDED:
        (native / name).parent.mkdir(exist_ok=True)
        shutil.copyfile(HERE / name, native / name)
    for name in ["LICENSE", "NOTICE"]:
        shutil.copyfile(CHECKOUT / name, native / name)
    (native / STAMP.name).write_text(stamp, encoding="ascii", newline="\n")
    remove_tree(FOLDER)
    native.rename(FOLDER)
    remove_tree(CHECKOUT)


def main():
    stamp = f"{COMMIT} {inputs_digest()}\n"
    if FOLDER.exists():
        if not STAMP.exists():
            raise SystemExit(f"{FOLDER} was not made by {Path(__file__).name}: delete it (or move it away, if you "
                             "changed something in it) and run this again")
        if STAMP.read_text(encoding="ascii") == stamp:
            return
    print(f"Fetching {URL} at {COMMIT[:7]}", flush=True)
    make_folder(stamp)
    print(f"Made {FOLDER}")


if __name__ == "__main__":
    main()
