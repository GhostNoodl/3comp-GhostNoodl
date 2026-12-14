# Banner model bake

- Scope: add a bounded CGFX-to-BNR1 bake and optional setup output; preserve owner changes and do not edit exalt-mods or Java.
- Reuse: cart_art texture decoding; existing feet format/mesh source (private modules, included by relative path with validation before access).
- Implemented: checked CGFX geometry/pose/visibility/material/camera reading, BNR1 serialization, planar TEV texture baking, optional setup model output, and host software preview. Reuses zakuro-gpu's TEV evaluator as well as existing texture and mesh readers.
- Verification: `cargo +1.95.0 test -p zakuro-android --lib` passed (111 passed, 6 ignored); `cargo +1.95.0 test -p zakuro-android --lib banner -- --ignored --nocapture` passed on the three requested local dumps. PNGs inspected in `target/banner-preview`.
- Omega Ruby: 1 model, 4 meshes, 7 bones, 4 source/6 output textures, 2,453,284 bytes. Alpha Sapphire: 1 model, 4 meshes, 7 bones, 5 source/7 output textures, 2,382,496 bytes. Both use rest skeletons, material animation frame zero, no embedded camera; previews show correctly placed logos and backgrounds.
- Awakening: 1 model, 4 meshes, 4 bones, 7 source textures; rejected at COMMON4 (TXOB type 0x20000009, unsupported by the existing texture decoder). No baked bounds/model/mesh preview; the flat Brand picture is retained. Real extraction verified stale-model removal and successful icon/banner output.
- Limits: skeletal SRT curves at frame zero (unreadable animation uses the complete rest pose); front unrotated screen billboards; perspective cameras without inherited transforms; unlit complex planar materials baked at 512x512. Other unsupported features reject the model. Camera and skeletal/visibility animation checks are synthetic; none of the three real dumps contains these animations or a camera. Android JNI/device rendering not tested; Java belongs to the coordinator. No formatting, commits, or Git state changes performed.
- Unsupported rendering features must reject the whole model so the picker uses its picture fallback.

## Banner pass 2 (in progress)

- Scope: front-facing billboard poses, rest-value fallback for unsupported material tracks, fixed lighting / ignored fog, bounded texture resolution across CBMD CGFX entries. Preserve BNR1 and JNI; no exalt-mods edits or Git mutations.
- Discovery: TXOB 0x20000009 is a cube texture (SPICA GfxTextureCube); 0x20000004 is the named reference. Verify local cube data before approximating it.
- Verification plan: synthetic regression and malformed-input tests, Android library suite, all readable local dumps through the ignored test, inspect every PNG. Real-dump test now writes PNGs only; prior binary artifacts are left untouched.
