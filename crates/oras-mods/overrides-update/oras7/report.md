# ORAS 1.4 enhancement ports

The rev3 cartridge override is the source of truth. Run `python ports.py` from this directory to regenerate the update C files. Each address and its local evidence are recorded in the replacement table in [ports.py](ports.py). The update overlay is built with its own code, exheader, CROs, and `static.crs` through the existing `Changes::read` harness. All 21 Native 60 hooks in this source target the main executable. The table-slot comment for the node frame setter is tracked because CRO callers reach the override indirectly through that slot.

## Alpha Sapphire

The exheader of the app's `as-usa-rev2-decrypted.cia` gives remaster 3, and the decrypted 1.4 CIA gives remaster 7. Both text segments start at `0x00100000`. Decoding their ExeFS code independently reproduced the supplied cartridge and update binaries byte for byte (5,439,488 bytes each).

The initial mapping used 32 ARM words at every aligned candidate, masking the immediate displacement of branches and PC-relative loads. This catches relocation while preserving the code that reads object fields. These matches required follow-up:

| rev3 → 1.4 | Evidence |
| --- | --- |
| `0014BF6C → 0014BFA4` | The updated `BL` at `0014BFA0` calls layout animation, and the return continues with the same reads at layout +`0x10` and +`0xB8` and vtable +`0x34`. The 28/32 window crosses into the adjacent fade draw and its relocated table. The other three layout returns also immediately follow calls to the mapped layout animation. |
| `0014BF90 → 0014BFC8` | The 19/32 window includes 13 moved jump entries. Full disassembly preserves the switches, field accesses, and tail destinations. The switch tables at `0014BFDC`, `0014C060`, `0014C3D8` move by `0x38` along with their entries. |
| `003932A4 → 00393530` | All executable instructions in the body match after relocation, including the dispatch at vtable +`0x54` and tail call. The pool still uses `006173F0` and its other literal moves from `005A551C` to `005A55FC`. |
| `0039FAC0 → 0039FD4C` | The three table entries move by `0x28C`, which accounts for the 29/32 start. The rest of the body, its `0x38/0x3C/0x58` stores, and the two pool values agree. The slot at `005DDFC4` moves to `005DE1B4` and contains the updated setter address. |
| `003BEA8C → 003BED84` | The other 32/32 match, `003BEEC0`, follows the **third** matrix copy. The cartridge's six BLs beginning at `003BEA88` correspond in order to those at `003BED80`, `003BEDE4`, `003BEEBC`, `003BEF20`, `003BEFA0`, and `003BF028`. The inclusive link-register interval is `003BED84–003BF02C`. |
| `0054EA0C → 0054EC14` | Both `0054EC14` and `0054EFCC` score 32/32. The aligned predecessor context is 48/48 only at the first, which is also the short-animation path's BL at `003AE8E4`. The BL at `003AE8F8` goes to the second for the long-animation path. |
| `005DD8AC → 005DDA9C` | The same three constructor/destructor literal pools move from `00378374/003783C8/00378418` to `00378600/00378654/003786A4`. The view position, target, and view-from-place pointers land in the same slots at vtable +`0x34/0x38/0x48`. |

The longer comparisons checked the fields beyond the first 32 words. The complete loop matched 132/132, including `0x0D/0x0E/0x10/0x14` and the scene manager's `0x18`. The particle mover matched 276/276, the layout stepper 91/91, the node stepper 20/20, the group stepper 57/57, view matrices with its alternate entry 137/137, view update 329/329, model world and bone writers 35/35 and 23/23, the model's slots tail entry and destination 5/5 and 91/91, the animation stepper 122/122, and camera push and aim 89/89 and 42/42. The pane matrix helper at `00322064 → 0032224C` matched 80/80. No structure-offset changes were needed in these routines. The complete fade draw matches 269/308 with the 39 differences accounted for by its three jump tables.

### 16:9 block for each ORAS title section

The perspective setter maps `00315974 → 00315B5C` (32/32). Its displaced instruction at `00315B68` is still `vmov.f64 d9, d1`. The last text instruction is `bx lr` at `00579800`. The page contains 2,044 zero bytes from `00579804` to `0057A000` (exclusive), and the 48-byte cave fits inside it. The scan found zero occupied cave bytes, zero aligned pointer words into the cave, and no incoming ARM branches, literal loads or ADR instructions. The cartridge cave at `00579700` lies inside the update's text.

```text
16:9 | update 7 | 3comp | Draws the top screen's 3D wider for 16:9: set the top screen shape to 16:9 too. Every top-screen camera's 5:3 projection is built 16/15 as wide, so the field keeps its shapes and shows more at the sides. The 2D on the top screen, menus and text boxes, is stretched a little
00579900 EEB09B41
00579904 EE18CA90
00579908 E59F1014
0057990C E04CC001
00579910 E59F1010
00579914 E15C0001
00579918 3D9F0A03
0057991C 3E688A80
00579920 E12FFF1E
00579924 3FCCCCCD
00579928 00133333
0057992C 3F888889
00315B68 EB098F64
```

Add this exact block under Alpha Sapphire `000400000011C500` and Omega Ruby `000400000011C400`. The Omega Ruby comparison below independently arrived at the same patch.

No addition is needed for No Outlines. Its existing update 7 entry zeros `BF800000/3F800000` at `0037A140/0037A144` and replaces the edge-pass BL at `0038C454 → 0038D400`.

### Verification

Commands below run from `S:\3comp`. Neither of the build outputs uses the worktree target directory.

```powershell
$scratch = 'S:\3comp\.scratch\upd-port\oras7'
$own = 'S:\3comp\local\build\zakuro-oras-worktree\crates\oras-mods\overrides-update\oras7'
$env:CARGO_TARGET_DIR = Join-Path $scratch 'cargo-target'
cargo build --offline --locked --release --manifest-path local/tmp/update-proof/harness/Cargo.toml --bin update-proof
python "$own/ports.py"
$harness = Join-Path $env:CARGO_TARGET_DIR 'release\update-proof.exe'
$rom = 'S:\3comp\local\roms\as-usa-rev2-decrypted.cia'
$update = Get-ChildItem 'S:\3comp\game_dumps\updates' -Filter '0004000E0011C500* (Decrypted).cia'
& $harness $rom $update.FullName "$scratch/as-native-build" "$own/as"
& $harness $rom $update.FullName "$scratch/as-stock-build"
python -B "$scratch/inspect_map.py" as headers
python "$scratch/inspect_map.py" as map
python "$scratch/inspect_map.py" as context 3BEA8C 54EA0C
python "$scratch/inspect_map.py" as cave 579900 30 579804 --updated
python "$scratch/proof.py" as cart-native baseline local/build/as-pc-60/000400000011C500.dll
python "$scratch/proof.py" as cart-native field local/build/as-pc-60/000400000011C500.dll
```

The offline Rust harness build passed (108 s). The Alpha Sapphire patched build completed in 742.06 s with 21 overrides and 525 compiled units. The stock build took 862.60 s with 524 compiled units. Neither run emitted a `no code at` diagnostic. The cartridge control reached frame 6000 with 40 tick records and 161 total `native60:` lines, matching the count in the previous proof. The harness labels one line `base remaster` after attaching the update. The version evidence above comes from reading the two exheaders independently.

Additional replay and measurement commands:

```powershell
$proof = "$scratch/proof.py"
foreach ($check in 'baseline','field','story','reload') { python $proof as native $check }
foreach ($check in 'field','baseline','story','reload') { python $proof as stock $check }
python $proof as wide wide "$scratch/as-stock-build/000400000011C500.dll" --codes "$scratch/as-wide.txt"
python -B "$scratch/summarize.py" as field
python -B "$scratch/summarize.py" as wide
python -B "$scratch/summarize.py" as story
python -B "$scratch/summarize.py" as reload
```

| Check | Stock update | Native 60 update | Result |
| --- | --- | --- | --- |
| Launch-sweep `press-a.replay` | 6,000 frames, 0 Native 60 lines | 6,000 frames, 40 tick records and 161 total Native 60 lines | Same log count as the cartridge Native 60 control. All completed into Birch's intro. |
| Cold boot, Littleroot, `probe-move` | 18,338 frames, 30 changes in every sampled 60-refresh window | 18,338 frames, 60 changes in every sampled 60-refresh window | 19 windows starting at frames 17848 through 18028 in steps of 10. Cartridge Native 60 also gave 60/60 in all 19. |
| Game speed on that route | First bedroom clock set to 12:03 at frame 14844 | Same frame, pixel-identical clock shot | 118 of 119 changed stock field pictures exactly recurred one refresh earlier in the Native 60 run. The nearest match for the other, stock frame 17849, was also one refresh earlier and differed by only 0.025 mean RGB levels. This is a fixed presentation offset over movement, with no accumulating route-time drift observed. |
| First battle and save | 35,167 frames, 483,328-byte save | 35,167 frames, 483,328-byte save | Same battle turn at the named shot and same 0:09 play time at the save prompt. The save hashes differed. |
| Reload and walk | 2,354 frames, continued in Birch's lab | 2,354 frames, continued in Birch's lab | Both took the recorded input and walked in the lab. The captured bottom-screen continue shot was identical and gives Ver. 1.4. |

Every run above exited 0 with no fatal error. The inputs were generated by the existing route compiler with its fixed console clock. The runs used fresh config and data directories, or a fresh copy of that mode's synthetic save data for reload. Game and decrypted update were staged together under the assigned scratch directory. The tests used the existing worktree desktop executable.

The 16:9 words ran as a Citra-format scratch cheat using the stock update DLL. The desktop embeds the enhancement list. This let the exact report block run without editing the shared list or rebuilding the executable. The engine reported one changed function interpreted, and the 17,843-frame run exited 0. At the outdoor checkpoint, `widthscale.py` ranked 0.9375 first with 2.78 mean grayscale error, versus 8.19 at 0.90 and 8.54 at 0.98. The left and right columns both had 240/240 nonblack pixels. Contact sheets are in the assigned scratch folder.

TODO(unknown): Native 60 was measured in the field. The first scripted battle played to completion, but battle-wide distinct-frame coverage, other battles, and the optional disabled-by-default animation evaluator were not exercised as separate checks. The 16:9 test covers the field, and does not cover all battle or cutscene cameras. No Outlines was only checked against the existing patch addresses in this pass.

## Omega Ruby

The exheader of `or-usa-rev2-decrypted.cia` gives remaster 3, and the decrypted 1.4 CIA gives remaster 7. Both text segments start at `0x00100000`. The independent ExeFS re-extraction exactly matched the supplied OR cartridge and update binaries (5,439,488 bytes each).

The [Omega Ruby rows in ports.py](ports.py) are the map from OR rev3 to OR 1.4. Generation first applies the cartridge deltas from `OMEGA_RUBY_MOVED` in `src/lib.rs`. The independently searched OR code confirms three hooks and one evaluator entry that are eight bytes later in this game. The short evaluator is a direct guest call used when the optional `N60_ANIMATION` bit is enabled.

| rev3 → 1.4 | Evidence |
| --- | --- |
| `0048D880 → 0048DA84` | Camera push, 89/89 normalized words. |
| `00491174 → 00491378` | Camera aim, 42/42 normalized words. |
| `004CFE58 → 004D005C` | Matrix copy, 11/11 words. The six updated BLs are at `003BED80`, `003BEDE4`, `003BEEBC`, `003BEF20`, `003BEFA0`, and `003BF028`. They resolve the `003BEA8C` tie between `003BED84` and `003BEEC0` in favor of the first. |
| `0054EA14 → 0054EC1C` | Both `0054EC1C` and `0054EFD4` score 32/32. The mapped short path calls `0054EC1C` at `003AE8E4`, and the long path calls `0054EFD4` at `003AE8F8`. The short evaluator matches 44/44. |
| `0014BF6C → 0014BFA4` | BL at `0014BFA0` reaches `0014D650`, and the following layout field loads and vtable dispatch are unchanged. The other mapped BLs are at `0012ADA4`, `0014BB78`, and `00371F98`. |
| `0014BF90 → 0014BFC8` | 269 of 308 normalized words identical. The 39 differences are the three moved jump tables and their targets. |
| `003932A4 → 00393530` | 21/22, with the single difference the relocated `005A551C → 005A55FC` pool value. The body and dispatch are unchanged. |
| `0039FAC0 → 0039FD4C` | 52/55, with all three differences the relocated local jump targets. The node-frame setter remains the vtable slot at `005DE1B4`. |
| `005DD8AC → 005DDA9C` | Literal pools at `00378600/00378654/003786A4` hold the new vtable. Slots +`0x34/0x38/0x48` hold the mapped position, target, and view-from-place functions. |

The full-range comparisons from the Alpha Sapphire section, rerun with OR cartridge and update bytes and the OR-specific source addresses, gave the same match counts. Their loop, animation, model, camera, layout and particle fields need no offset changes. The four changed late addresses still use the same argument structure.

The 16:9 setter at `00315B5C` (32/32) also contains `vmov.f64 d9, d1` at `00315B68`. The OR version's last `bx lr` is at `00579808`, and 2,036 zero bytes occupy the rest of the text page to `0057A000`. The 48-byte cave at `00579900` has no nonzero bytes, aligned pointers, incoming ARM branches, literal loads or ADR instructions. Use the exact 16:9 block above. The existing OR No Outlines entry uses the same verified two constants and BL as AS.

Omega Ruby 1.4 builds and links on the PC with this override (2026-12-14). TODO(unknown): it has not been run.
