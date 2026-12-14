# Pok?mon Gen 7 v1.2 enhancement port

Scope is the USA cartridge builds paired with their local decrypted v1.2 updates. The shared PLAN and integration files are outside this session's owned directories. This report records the port and proof status for the coordinator.

Run commands from the workspace root in PowerShell. Scratch scripts and captures live in .scratch/upd-port/gen7. The cartridge C files remain authoritative. Run ports.py from this directory to regenerate the C output.

## Ultra Sun

Reading the CIA's NCCH exheader at SCI + 0x0E gives remaster **2**. The cartridge exheader gives 0. The code extracted directly from each input was byte-identical to the matching supplied code.bin (5,914,624 cartridge bytes and 5,922,816 update bytes). The update provides its own SequencePlayer.cro, Object.cro and static.crs, each with different contents from the cartridge.

### Native 60 and Start-to-skip

The table scores compare 32 ARM words at every aligned candidate after masking ARM branch and PC-relative load displacements. Each listed code/CRO hit was unique. A 32-word window can include a literal pool or the next function when the matched function is short.

| Target | Cartridge | Update 2 | Evidence |
|---|---|---|---|
| Picture vertex-color setter | 002A9170 | 002A9290 | 32/32 |
| NetApp menu cursor update | 002F0B84 | 002F0E9C | 32/32 |
| Menu cursor update | 002F0B8C | 002F0EA4 | 32/32 |
| SetVtxColorElementOfPicturePane | 00318E34 | 00319394 | 32/32 |
| Application tick | 00328130 | 0032889C | 32/32 |
| TraverseModelFast(DagNode*) | 0032BA34 | 0032C1A0 | 32/32 |
| TraverseModelFast() | 0032BADC | 0032C248 | 30/32. Compared the whole 72-byte body, the 8-byte pool and the walker call. The visitor table moves from 006482E8 to 0064A314. The scene graph singleton moves from 0066EFCC to 00670FCC and still follows +0x20, +0x10. Walker moves from 005A0764 to 005A2454. |
| TraverseModelFastFromChild | 0032BC20 | 0032C38C | 31/32. Compared the whole 60-byte body and pool. It shares the mapped visitor and walker; the child link is still at +0x10. |
| TransformNode world calculation | 0032C630 | 0032CD9C | 32/32 |
| SceneRenderPath::SetCamera | 0033F098 | 0033F804 | 32/32 |
| LytWk::Update | 00359438 | 0035A318 | 32/32 |
| Fade update | 003D40BC | 003D5544 | 32/32 |
| GameManager buffer swap | 00400EF4 | 0040251C | 32/32 |
| GameManager draw | 00400FA4 | 004025CC | 32/32 |
| GameManager vsync wait | 00401710 | 00402D38 | 32/32 |
| PreDrawFunc trampoline | 004064BC | 00407AE4 | 31/32. The entire function is BX LR in both builds. The mismatch is later in the window. |
| BaseCamera::GetViewMatrix | 004BFB44 | 004C1834 | 32/32 |
| SequencePlayer camera | CRO +F1D0 | CRO +F1DC | 32/32 against the update CRO |
| SequencePlayer virtual update | CRO +5E40 | CRO +5D90 | 32/32, vtable relocation in the update module at +0x1ECB4 |
| UI device manager singleton | 006A5518 | 006A7558 | GetUiDeviceManager export resolves at 00104A40 in both static.crs files. LDR reads the pointer literal at 00104A4C. |

### Proposed 16:9 block

Add under Ultra Sun (00040000001B5000). The perspective builder maps from 0x3622D4 to 0x3631CC (32/32); the hook replaces the same EEB0AA60 at +0x18. It saves LR at entry and saves the aspect in s20. The update exheader places the end of text at 0x5BB818 and the end of its last mapped page at 0x5BC000. The padding contains 0 nonzero words. There are 0 static ARM branch targets, PC-relative loads or absolute words naming the 56-byte cave at 0x5BB900. The block carries the cartridge's position-independent cave instructions and encodes BL from its new hook to the new cave.

~~~text
16:9 | update 2 | 3comp | Draws the top screen's 3D wider for 16:9: set the top screen shape to 16:9 too. Every top-screen camera's 5:3 projection is built 16/15 as wide, so the field keeps its shapes and shows more at the sides. The 2D on the top screen, menus and text boxes, is stretched a little
005BB900 EEB0AA60
005BB904 E52D1004
005BB908 EE1ACA10
005BB90C E59F1018
005BB910 E04CC001
005BB914 E59F1014
005BB918 E15C0001
005BB91C E49D1004
005BB920 3D9F0A03
005BB924 3E2AAA00
005BB928 E12FFF1E
005BB92C 3FCCCCCD
005BB930 00133333
005BB934 3F888889
003631E4 EB0961C5
~~~

The Ultra Sun section already has No Outlines for update 2 at 0x42FBA4.

### Commands and verification status

~~~powershell
$env:PYTHONDONTWRITEBYTECODE = '1'
$proof = (Resolve-Path .scratch/upd-port/gen7).Path
$ports = (Resolve-Path local/build/zakuro-oras-worktree/crates/oras-mods/overrides-update/gen7).Path
python "$proof/inspect_update.py" us unpack
python "$proof/inspect_update.py" us map
$env:DIS_FLAGS = '--all'
python "$proof/diff_arm.py" us 32badc:32c248:144 32bc20:32c38c:100 4064bc:407ae4:30 104a40:104a40:10
python "$proof/check_wide.py" us 3631cc
python "$ports/ports.py" us
$env:CARGO_TARGET_DIR = "$proof/target"
$env:CARGO_NET_OFFLINE = 'true'
cargo build --release --locked --manifest-path local/tmp/update-proof/harness/Cargo.toml
$rom = (Get-Item 'game_dumps/Pokemon Ultra Sun (USA)*').FullName
$update = (Get-Item 'game_dumps/updates/0004000E001B5000*(Decrypted).cia').FullName
$env:TEMP = $proof
$env:TMP = $proof
& "$proof/target/release/update-proof.exe" $rom $update "$proof/us/stock"
& "$proof/target/release/update-proof.exe" $rom $update "$proof/us/ported" "$ports/us"
~~~

The offline release build of the harness succeeded in 1m54s. The stock and ported title builds succeeded. The port compiled 578 objects in 975.77 s and generated 17 overrides, with zero `no code at` diagnostics. PC replay results follow.

### Ultra Sun CRO and input-layout audit

- SequencePlayer virtual update body and pool span 119 words. Of those, 109 are byte-identical. The other 10 are relocated BL instructions. Imports resolve to the same names. The six changed local branch targets each matched uniquely at 32/32: 1026C to 1027C, FF00 to FF10, 1045C to 104DC, 103BC to 1043C, FEA0 to FEB0 and 12E14 to 12E94. The literal values and the imported mDialogStartTick relocation agree.
- The sequence camera body and pool span 328 words, of which 316 are identical. The 12 remaining BL instructions call the same imports or the mapped local helper +10080 to +10090 (32/32). Its literal values and relocation of +F04 agree. Update +F2B4 reads Player +B8, and draw +8C38 uses Drawing +70 and +F0.
- Updated seek setter +4F10 (cartridge +4FC0) retains Player offsets +60C, +614, +618 and +611. Consumer +4C60 reads +60C and calls +F700. Update +FF20 handles pause +47C and +4A0, and +FF38 writes the acknowledgment at +494. Virtual update +5F08 checks +624 and +5F4C reads +18. Update +4CB0 tests mode +4. +F70C reads Player +B4. +10260 reads SeqFile at sequence +8. Object +E234/+E238 caches SESD +0x0C at SeqFile +0x10, and +DEF0 compares its +0x0C and +0x10.
- GetButton at 0x1049C8 reads manager +0x24. The named IsTrigger export moves from 0x4B5064 to 0x4B6D54. Its helper at 0x1054DC uses button offsets +0x1C and +0x1D to select +0x34, +0x30 or +0x44. 0x4B6D8C reads triggers +4.

### Ultra Sun widescreen PC proof

~~~powershell
python "$proof/proof_run.py" us run-stock stock --save --window 3398 4002
python "$proof/proof_run.py" us run-wide stock --save --wide 3631e4 5bb900
python "$proof/proof_sheet.py" us run-stock run-wide wide 3444 3535 3776 3867 4048
~~~

Both runs attached the v0.0.2 update, loaded the copied save and reached the field. Both completed 4,079 refreshes, with exit 0 and zero fatal errors (127.95 s stock, 68.35 s widescreen including capture overhead and concurrent workload). The stock title library came from the offline harness in 512.23 s, 576 objects. The runtime reads its enhancement list at compile time, so the proof runner supplied the exact proposed words in an enabled scratch data/cheats/00040000001B5000.txt. The existing executable logged one enabled external cheat. Each of the five field frames fit 0.9375 on widthscale.py, with mean absolute errors of 5.02, 4.97, 5.00, 5.09 and 5.04 of 255. The contact sheet at .scratch/upd-port/gen7/us/wide.png shows the sides drawn in all five frames.


## Ultra Moon

The cartridge exheader gives remaster 0 and the decrypted v1.2 update gives 2. Extraction matched the supplied code files exactly (5,914,624 to 5,922,816 bytes). The update main executable differs from Ultra Sun's in 269,346 aligned words, so Ultra Moon has its own cart-to-update map. The exhaustive masked search found one candidate per entry.

| Target | Cartridge | Update 2 | Evidence |
|---|---|---|---|
| Picture vertex-color setter | 002A9170 | 002A9290 | 32/32 |
| NetApp menu cursor update | 002F0B84 | 002F0E9C | 32/32 |
| Menu cursor update | 002F0B8C | 002F0EA4 | 32/32 |
| SetVtxColorElementOfPicturePane | 00318E34 | 00319394 | 32/32 |
| Application tick | 00328130 | 0032889C | 32/32 |
| TraverseModelFast(DagNode*) | 0032BA34 | 0032C1A0 | 32/32 |
| TraverseModelFast() | 0032BADC | 0032C248 | 30/32. Full body compared by hand. The same updated visitor table (0064A314) and singleton (00670FCC) replace 006482E8 and 0066EFCC. Walker 005A076C to 005A2454. |
| TraverseModelFastFromChild | 0032BC20 | 0032C38C | 31/32. Full body and relocated visitor literal compared by hand. Calls the same walker and reads the child link at +0x10. |
| TransformNode world calculation | 0032C630 | 0032CD9C | 32/32 |
| SceneRenderPath::SetCamera | 0033F098 | 0033F804 | 32/32 |
| LytWk::Update | 00359438 | 0035A318 | 32/32 |
| Fade update | 003D40C0 | 003D5548 | 32/32 |
| GameManager buffer swap | 00400EF8 | 00402520 | 32/32 |
| GameManager draw | 00400FA8 | 004025D0 | 32/32 |
| GameManager vsync wait | 00401714 | 00402D3C | 32/32 |
| PreDrawFunc trampoline | 004064C0 | 00407AE8 | 31/32. The named GameSys::GameProc::PreDrawFunc export in each static.crs identifies the one-instruction BX LR body. |
| BaseCamera::GetViewMatrix | 004BFB4C | 004C1834 | 32/32 |
| SequencePlayer camera | CRO +F1D0 | CRO +F1DC | 32/32. Updated body and pool equal Ultra Sun's. |
| SequencePlayer virtual update | CRO +5E40 | CRO +5D90 | 32/32. Updated body, pool and vtable relocation equal Ultra Sun's. |
| UI device manager singleton | 006A5518 | 006A7558 | Same named getter at 00104A40 reads its literal at 00104A4C. |

The Ultra Moon update's SequencePlayer.cro differs from Ultra Sun's in 34 bytes. The native-60 camera body and pool +F1DC..+F6FC (exclusive), Start update +5D90..+5F6C, vtable slot +1ECB4, drawing region +8C38..+8D60, pause/acknowledgement code +FF20..+FF40 and sequence reader +10260 each match byte for byte. Both update Object.cro files are identical, including the SeqFile length reader.

### Proposed 16:9 block

Add under Ultra Moon (00040000001B5100) using the exact Ultra Sun block above. The independently matched builder is 0x3631CC (32/32), the hook is 0x3631E4, and the 56-byte cave at 0x5BB900 lies in all-zero text-page padding (0x5BB818 through 0x5BBFFF). The static target and reference scans each found zero hits to that cave. Ultra Moon already has No Outlines for update 2 at 0x42FBA8.

### Commands

~~~powershell
python "$proof/inspect_update.py" um unpack
python "$proof/inspect_update.py" um map
python "$proof/diff_arm.py" um 32badc:32c248:50 32bc20:32c38c:40 4064c0:407ae8:30
python "$proof/compare_builds.py" us um update:SequencePlayer.cro:5d90:5f6c update:SequencePlayer.cro:f1dc:f6fc update:SequencePlayer.cro:4c60:61e0 update:SequencePlayer.cro:1ecb4:1ecc0 update:SequencePlayer.cro:8c38:8d60 update:SequencePlayer.cro:ff20:ff40 update:SequencePlayer.cro:10260:10264
python "$proof/check_wide.py" um 3631cc
python "$ports/ports.py" um
python "$proof/build_proof.py" um stock
python "$proof/build_proof.py" um ported
~~~

The titles build and link on the PC with these overrides (2026-12-14). TODO(unknown): they have not been run.

## Sun and Moon

Each v1.2 update's own NCCH exheader gives remaster **2**. Both cartridges give 0. Each extracted pair exactly matched its supplied code.bin (5,713,920 cartridge bytes to 5,722,112 update bytes). Sun and Moon's updated main executables differ in **53 aligned words**. Each address was independently searched against both updates, yielding the same unique results below. Each update contains its own SequencePlayer.cro and Object.cro.

| Target | Cartridge, both | Update 2, both | Evidence |
|---|---|---|---|
| Picture vertex-color setter | 002A79A8 | 002A7AC8 | 32/32 |
| NetApp menu cursor update | 002E9CC4 | 002E9FC4 | 32/32 |
| Menu cursor update | 002E9CCC | 002E9FCC | 32/32 |
| SetVtxColorElementOfPicturePane | 003115D4 | 00311B14 | 32/32 |
| Application tick | 0031FF54 | 0032069C | 32/32 |
| TraverseModelFast(DagNode*) | 00323510 | 00323C58 | 32/32 |
| TraverseModelFast() | 003235B8 | 00323D00 | 30/32. Compared complete body and the two relocated pool words and mapped walker. |
| TraverseModelFastFromChild | 003236FC | 00323E44 | 31/32. Compared complete body, relocated visitor and the call to walker 0057E854 (was 0057CA8C). |
| TransformNode world calculation | 00323EA8 | 003245F0 | 32/32 |
| SceneRenderPath::SetCamera | 00336910 | 00337058 | 32/32 |
| LytWk::Update | 00350CD8 | 00351B94 | 32/32 |
| Fade update | 003C27AC | 003C3C00 | 32/32 |
| GameManager buffer swap | 003EEBE4 | 003F01A0 | 32/32 |
| GameManager draw | 003EEC94 | 003F0250 | 32/32 |
| GameManager vsync wait | 003EF408 | 003F09C4 | 32/32 |
| PreDrawFunc trampoline | 003F3B28 | 003F50E4 | 31/32. Named static.crs export, complete body is a single BX LR. |
| BaseCamera::GetViewMatrix | 004A3818 | 004A55E0 | 32/32 |
| SequencePlayer camera | CRO +EC3C | CRO +EC44 | 32/32 in both supplied update modules |
| SequencePlayer virtual update | CRO +59D8 | CRO +5928 | 32/32 in both supplied update modules |
| UI device manager singleton | 00673BE0 | 00675C30 | In both, the named getter at 00104A40 reads the literal at 00104A4C. |

### Proposed 16:9 block

Add this block under Sun (0004000000164800) and under Moon (0004000000175E00). Builder 0x359BE0 to 0x35AAB4 is a unique 32/32 match in each. Its hook at 0x35AACC replaces EEB0AA60. Exheader text ends at 0x5976A0 and its last mapped page ends at 0x598000. The padding is zero and the static scan found no reference to the 56-byte cave at 0x597700.

~~~text
16:9 | update 2 | 3comp | Draws the top screen's 3D wider for 16:9: set the top screen shape to 16:9 too. Every top-screen camera's 5:3 projection is built 16/15 as wide, so the field keeps its shapes and shows more at the sides. The 2D on the top screen, menus and text boxes, is stretched a little
00597700 EEB0AA60
00597704 E52D1004
00597708 EE1ACA10
0059770C E59F1018
00597710 E04CC001
00597714 E59F1014
00597718 E15C0001
0059771C E49D1004
00597720 3D9F0A03
00597724 3E2AAA00
00597728 E12FFF1E
0059772C 3FCCCCCD
00597730 00133333
00597734 3F888889
0035AACC EB08F30B
~~~

Both sections already have No Outlines for update 2 at 0x41CFCC.

### Commands

~~~powershell
foreach ($game in @('sun', 'moon')) {
    python "$proof/inspect_update.py" $game unpack
    python "$proof/inspect_update.py" $game map
    python "$proof/check_wide.py" $game 35aab4
    python "$proof/diff_arm.py" $game 3235b8:323d00:50 3236fc:323e44:40 3f3b28:3f50e4:30 104a40:104a40:10
}
python "$proof/compare_builds.py" sun moon
python "$ports/ports.py" sm
~~~

The titles build and link on the PC with these overrides (2026-12-14). TODO(unknown): they have not been run.

