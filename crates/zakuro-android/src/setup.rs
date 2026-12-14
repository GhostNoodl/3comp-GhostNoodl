//! EmblemDS's setup, on the device: from the player's own copy of one of the games it plays
//! ([`Game`]) and, optionally, its DLC, it builds the game's native code: 3dsrecomp writes the
//! game's code as C and the clang the APK carries (android/exalt/clang-kit.py) compiles and links
//! it into title.so. For Fire Emblem Awakening it also builds the mod layers (exalt-mods: the feet
//! models, Naga's Tear) and compiles in Awakening's overrides (Recall Fate, the feet ground hook,
//! the Bonus Box). The Gen 6 and Gen 7 Pokemon games compile in oras-mods' native 60 fps overrides.
//! ExaltSetup.java copies the files in, calls setup, and installs the result as the game.
//! Nothing of the game is shipped with the app.
//!
//! The clang programs sit in the app's native library folder (the only place Android lets an app
//! run programs from), their libraries beside them (LD_LIBRARY_PATH), and their headers and
//! runtime in the files the kit's zip was unpacked to.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jintArray, jstring};
use jni::JNIEnv;

/// what setup is doing, for the start page: 0 idle, 1 feet, 2 Naga's Tear, 3 writing the C,
/// 4 compiling, 5 linking, 6 done
static STAGE: AtomicU32 = AtomicU32::new(0);
static DONE: AtomicU32 = AtomicU32::new(0);
static TOTAL: AtomicU32 = AtomicU32::new(0);
static CANCEL: AtomicBool = AtomicBool::new(false);

use crate::code_cache;
use crate::setup_game::Game;

/// clang's target: the API level EmblemDS starts at (Android 11)
const TARGET: &str = "--target=aarch64-linux-android30";
/// clang's flags besides the kit's paths (which change with every install), all part of the build cache's
/// toolchain key: one changed here must not link objects compiled without it
const FLAGS: [&str; 6] = [TARGET, "-Qunused-arguments", "-Wl,-z,max-page-size=16384", "-Wl,--no-undefined", "-Wl,--no-as-needed", "-lm"];

fn stage(stage: u32, done: u32, total: u32) {
    DONE.store(done, Ordering::Relaxed);
    TOTAL.store(total, Ordering::Relaxed);
    STAGE.store(stage, Ordering::Release);
}

fn string(env: &mut JNIEnv, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(s).map(Into::into).unwrap_or_default()
}

fn answer(env: &mut JNIEnv, text: Option<String>) -> jstring {
    match text {
        Some(text) => env.new_string(text).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
        None => std::ptr::null_mut(),
    }
}

/// An open file handed over by Java (ParcelFileDescriptor.detachFd), or None for -1. It is closed here.
fn handed_over(fd: jint, name: &str) -> Option<Result<zakuro_fs::RomImage, zakuro_fs::FsError>> {
    use std::os::fd::FromRawFd;
    // SAFETY: the caller detached the descriptor, so nothing else owns or closes it.
    (fd >= 0).then(|| zakuro_fs::RomImage::from_file(unsafe { std::fs::File::from_raw_fd(fd) }, PathBuf::from(name)))
}

/// Whether the files are a game setup can use: its title ID ("%016X"), its product code and the name in its
/// icon, a line each, when they are, else why not. Taken as open files, as a document Android's picker gave can't
/// be opened again by its path: so a game is known before its file is copied.
fn inspect(rom: jint, dlc: jint) -> Result<String, String> {
    // both are owned from here on, so both are closed whichever is refused
    let (rom, dlc) = (handed_over(rom, "game"), handed_over(dlc, "dlc"));
    let rom = rom.ok_or("The game file can't be opened.")?;
    let title = rom.and_then(zakuro_fs::Title::from_rom).map_err(|e| format!("The game file can't be read: {e}. It must be a decrypted .3ds, .cci or .cia."))?;
    Game::of(&title)?;
    let program_id = title.program_id();
    if let Some(dlc) = dlc {
        let dlc = dlc.and_then(zakuro_fs::Dlc::from_rom).map_err(|e| format!("The DLC file can't be used: {e}. It must be the decrypted DLC .cia."))?;
        // DLC is under the game's unique ID (the low half), or the one the game asks for (Fates)
        if !zakuro_core::loader::is_dlc_of(dlc.title_id, program_id) {
            return Err(format!("The DLC file is DLC for another game ({:016X}).", dlc.title_id));
        }
    }
    let line = |text: &str| text.split_whitespace().collect::<Vec<_>>().join(" ");
    let name = title.exefs_file("icon").and_then(zakuro_fs::smdh::Smdh::parse).map(|smdh| line(&smdh.name)).unwrap_or_default();
    Ok(format!("{program_id:016X}\n{}\n{name}", line(title.ncch.product_code.trim_end_matches('\0'))))
}

#[no_mangle]
pub extern "system" fn Java_io_github_zakuro_android_ExaltSetup_nativeInspect<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    rom: jint,
    dlc: jint,
) -> jstring {
    crate::platform::init_log();
    let result = std::panic::catch_unwind(|| inspect(rom, dlc))
        .unwrap_or_else(|_| Err("The game file can't be checked; the diagnostic log has the details.".to_owned()));
    answer(&mut env, Some(result.unwrap_or_else(|problem| problem)))
}

/// Whether update is a decrypted update of the game at rom: the update's title ID ("%016X") when it is,
/// else why not.
fn inspect_update(rom: &Path, update: &Path) -> Result<String, String> {
    let title = zakuro_fs::Title::load(rom).map_err(|e| format!("The game file can't be read: {e}"))?;
    let update = load_update(title.program_id(), update)?;
    Ok(format!("{:016X}", update.title_id))
}

/// The update at path, when it is a decrypted update of the game program_id.
fn load_update(program_id: u64, path: &Path) -> Result<zakuro_fs::Update, String> {
    let update = zakuro_fs::Update::load(path).map_err(|e| format!("The update file can't be read: {e}. It must be the game's decrypted update .cia."))?;
    crate::setup_game::check_update(program_id, update.title_id)?;
    Ok(update)
}

#[no_mangle]
pub extern "system" fn Java_io_github_zakuro_android_ExaltSetup_nativeInspectUpdate<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    rom: JString<'a>,
    update: JString<'a>,
) -> jstring {
    crate::platform::init_log();
    let (rom, update) = (string(&mut env, &rom), string(&mut env, &update));
    let result = std::panic::catch_unwind(|| inspect_update(Path::new(&rom), Path::new(&update)))
        .unwrap_or_else(|_| Err("The update file can't be checked; the diagnostic log has the details.".to_owned()));
    answer(&mut env, Some(result.unwrap_or_else(|problem| problem)))
}

/// [the cartridge release's remaster version, the installed update's title version or -1]: the picker's version label.
fn versions(rom: &Path, update: Option<&Path>) -> Result<[i32; 2], String> {
    let title = zakuro_fs::Title::load(rom).map_err(|e| format!("The game file can't be read: {e}"))?;
    let updated = match update {
        Some(path) => i32::from(load_update(title.program_id(), path)?.version),
        None => -1,
    };
    Ok([i32::from(title.exheader.remaster_version), updated])
}

/// update: empty for none. Null when either file can't be read (logged).
#[no_mangle]
pub extern "system" fn Java_io_github_zakuro_android_ExaltSetup_nativeVersions<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    rom: JString<'a>,
    update: JString<'a>,
) -> jintArray {
    crate::platform::init_log();
    let (rom, update) = (string(&mut env, &rom), string(&mut env, &update));
    let update = (!update.is_empty()).then(|| PathBuf::from(update));
    let result = std::panic::catch_unwind(|| versions(Path::new(&rom), update.as_deref()))
        .unwrap_or_else(|_| Err("reading the versions panicked".to_owned()));
    match result {
        Ok(values) => match env.new_int_array(2) {
            Ok(array) => {
                let _ = env.set_int_array_region(&array, 0, &values);
                array.into_raw()
            }
            Err(_) => std::ptr::null_mut(),
        },
        Err(problem) => {
            log::warn!("versions of {rom}: {problem}");
            std::ptr::null_mut()
        }
    }
}

/// [stage, done, total]
#[no_mangle]
pub extern "system" fn Java_io_github_zakuro_android_ExaltSetup_nativeProgress<'a>(env: JNIEnv<'a>, _: JClass<'a>) -> jintArray {
    let values = [STAGE.load(Ordering::Acquire) as i32, DONE.load(Ordering::Relaxed) as i32, TOTAL.load(Ordering::Relaxed) as i32];
    match env.new_int_array(3) {
        Ok(array) => {
            let _ = env.set_int_array_region(&array, 0, &values);
            array.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_io_github_zakuro_android_ExaltSetup_nativeSetCancelled<'a>(_: JNIEnv<'a>, _: JClass<'a>, cancelled: jboolean) {
    CANCEL.store(cancelled != 0, Ordering::Release);
}

/// Sets the flag when dropped.
struct SetOnDrop<'a>(&'a AtomicBool);

impl Drop for SetOnDrop<'_> {
    fn drop(&mut self) {
        self.0.store(true, Ordering::Release);
    }
}

/// What this app compiles into the title (code_cache::identity), 64 hex digits, or why it can't tell.
/// id is the title ID, 16 hex digits; update the game's installed update, "" for none.
#[no_mangle]
pub extern "system" fn Java_io_github_zakuro_android_ExaltSetup_nativeCodeIdentity<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    id: JString<'a>,
    update: JString<'a>,
) -> jstring {
    crate::platform::init_log();
    let (id, update) = (string(&mut env, &id), string(&mut env, &update));
    let result = u64::from_str_radix(&id, 16).map_err(|e| format!("Not a title ID: {id:?} ({e})")).and_then(|program_id| {
        std::panic::catch_unwind(|| code_identity(program_id, (!update.is_empty()).then(|| Path::new(&update))))
            .unwrap_or_else(|_| Err(format!("What {id}'s code is built from can't be read.")))
    });
    answer(&mut env, Some(result.unwrap_or_else(|problem| problem)))
}

/// code_cache::identity of the game program_id built with the update at update, if any.
fn code_identity(program_id: u64, update: Option<&Path>) -> Result<String, String> {
    let update = update.map(|path| load_update(program_id, path)).transpose()?;
    let sources = code_cache::override_sources(program_id, update.as_ref().map(|update| update.title.exheader.remaster_version))?;
    Ok(code_cache::identity(&sources, update.map(|update| (update.title_id, update.version))))
}

/// Builds the layers into `layers/<name>` and the game code into `work/title.so`, from the game's update
/// at `update` when it isn't "", reusing the objects kept in `cache` from the game's last build and
/// keeping this build's there. Null when done, else what went wrong.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_io_github_zakuro_android_ExaltSetup_nativeBuild<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    rom: JString<'a>,
    work: JString<'a>,
    kit: JString<'a>,
    programs: JString<'a>,
    layers: JString<'a>,
    data: JString<'a>,
    cache: JString<'a>,
    update: JString<'a>,
    feet: jboolean,
    naga: jboolean,
) -> jstring {
    let [rom, work, kit, programs, layers, data, cache, update] =
        [&rom, &work, &kit, &programs, &layers, &data, &cache, &update].map(|s| PathBuf::from(string(&mut env, s)));
    // "" is no mods folder: the game's code as it is on the disc
    let data = (!data.as_os_str().is_empty()).then_some(data);
    // "" is no update: the cartridge release's code
    let update = (!update.as_os_str().is_empty()).then_some(update);
    crate::platform::init_log();
    // The generated C can leave hundreds of MB dirty in memory, enough for Android's low-memory
    // killer to end setup. Flushing every second limits how much can accumulate.
    let finished = AtomicBool::new(false);
    // a panic must not leave this function: it would abort the app before Java removes setup's gigabytes
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| std::thread::scope(|scope| {
        scope.spawn(|| {
            extern "C" {
                fn sync();
            }
            while !finished.load(Ordering::Acquire) {
                unsafe { sync() };
                std::thread::sleep(std::time::Duration::from_secs(1));
            }
        });
        // set on the way out, also by a panic: the scope waits for the flushing thread before it returns
        let _finish = SetOnDrop(&finished);
        build(&rom, &work, &kit, &programs, &layers, data.as_deref(), &cache, update.as_deref(), feet != 0, naga != 0)
    })))
    .unwrap_or_else(|_| Err("The game build failed unexpectedly; the diagnostic log has the details.".to_owned()));
    if let Err(error) = &result {
        log::error!("EmblemDS setup: {error}");
    }
    stage(if result.is_ok() { 6 } else { 0 }, 0, 0);
    answer(&mut env, result.err())
}

/// data is the game's data folder whose mods (code patches, modules) are built into the code; cache
/// holds the objects kept from the game's last build; update is the game's decrypted update, whose code
/// and modules are built in place of the cartridge release's.
#[allow(clippy::too_many_arguments)]
fn build(rom: &Path, work: &Path, kit: &Path, programs: &Path, layers: &Path, data: Option<&Path>, cache: &Path, update: Option<&Path>, feet: bool, naga: bool) -> Result<(), String> {
    if CANCEL.load(Ordering::Acquire) {
        return Err("Setup was stopped.".into());
    }
    let started = std::time::Instant::now();
    let title = zakuro_fs::Title::load(rom).map_err(|e| format!("The game file can't be read: {e}"))?;
    let game = Game::of(&title)?;
    if (feet || naga) && !game.has_awakening_mods() {
        return Err(format!("The feet mod and Naga's Tear are for Fire Emblem Awakening only, not {game:?}."));
    }
    if feet {
        stage(1, 0, 0);
        let made = exalt_mods::feet::build(&title, &layers.join("Feet"), &|done, total| stage(1, done as u32, total as u32))?;
        log::info!("EmblemDS setup: feet for {made} bodies");
    }
    if naga {
        stage(2, 0, 0);
        exalt_mods::naga::layer(&title, &layers.join("Naga's Tear"))?;
        log::info!("EmblemDS setup: Naga's Tear layer built");
    }
    let program_id = title.program_id();
    drop(title);
    let remaster = match update {
        Some(update) => {
            let update = load_update(program_id, update)?;
            log::info!("EmblemDS setup: building with the update to v{}", zakuro_fs::version_name(update.version));
            Some(update.title.exheader.remaster_version)
        }
        None => None,
    };
    if CANCEL.load(Ordering::Acquire) {
        return Err("Setup was stopped.".into());
    }
    // 3dsrecomp replaces functions by address, so only supply overrides made for this title's build of its code.
    let sources = code_cache::override_sources(program_id, remaster)?;
    let overrides: Vec<(&str, &str)> = sources.iter().map(|(name, text)| (*name, text.as_str())).collect();
    compile(rom, work, kit, programs, program_id, data, cache, update, &overrides)?;
    log::info!("EmblemDS setup: built in {:.0} s", started.elapsed().as_secs_f64());
    Ok(())
}

/// Writes the game's code as C (with the given overrides, as name and C source) and compiles and links
/// it into `work/title.so` with the clang the APK carries. `data` is the game's data folder whose mods
/// (code patches, modules) are built into the code, `update` the game's update, whose code and modules
/// replace the cartridge release's. Objects whose C is unchanged since the last build
/// are taken from `cache` instead of compiled (code_cache), and this build's are kept there.
#[allow(clippy::too_many_arguments)]
fn compile(
    rom: &Path,
    work: &Path,
    kit: &Path,
    programs: &Path,
    program_id: u64,
    data: Option<&Path>,
    cache: &Path,
    update: Option<&Path>,
    overrides_in: &[(&str, &str)],
) -> Result<(), String> {
    // the overrides, as files 3dsrecomp reads (an empty folder when there are none)
    let overrides = work.join("overrides");
    let _ = std::fs::remove_dir_all(&overrides);
    std::fs::create_dir_all(&overrides).map_err(|e| e.to_string())?;
    for (name, text) in overrides_in {
        std::fs::write(overrides.join(name), text).map_err(|e| format!("{name}: {e}"))?;
    }
    let generated = work.join("generated");
    let _ = std::fs::remove_dir_all(&generated);

    // clang's libraries are found beside it (the app's own are loaded already: the variable only
    // reaches the programs setup starts, clang and lld)
    std::env::set_var("LD_LIBRARY_PATH", programs);
    let paths = [
        format!("--sysroot={}", kit.join("sysroot").display()),
        format!("-resource-dir={}", kit.join("lib/clang/21").display()),
        format!("--ld-path={}", programs.join("libexalt-ld-.so").display()),
    ];
    let flags: Vec<&str> = paths.iter().map(String::as_str).chain(FLAGS).collect();
    let compiler = recomp3ds::compile::Compiler::new(programs.join("libexalt-clang.so"), &flags);
    if !compiler.runs() {
        return Err("The compiler that comes with 3comp does not run on this device.".into());
    }
    stage(3, 0, 0);
    let changes = zakuro_core::recompile_changes::Changes::read(rom, update, program_id, data)
        .map_err(|e| format!("The code of a mod or of the update can't be read ({e}). Check the mod or turn it off, then try again."))?;
    if let Some(changes) = &changes {
        log::info!("EmblemDS setup: the update and mods change {}", changes.describe());
    }
    let modules = |path: &str| changes.as_ref()?.module(path);
    let mods = match &changes {
        Some(changes) => recomp3ds::Mods { code: changes.code.as_deref(), exheader: changes.exheader.as_deref(), romfs: Some(&modules) },
        None => recomp3ds::Mods::default(),
    };
    let failed = |e: String| if e == "stopped" { "Setup was stopped.".to_owned() } else { format!("Building the game code failed: {e}") };
    // what recomp3ds::build::build does, with only the C that changed since the last build compiled
    let c = recomp3ds::build::generate(rom, |_| generated.clone(), Some(&overrides), mods, &|event| match event {
        recomp3ds::build::Event::Generated { files, bytes, overrides } => {
            log::info!("EmblemDS setup: game code written as C, {files} files, {} MB, {overrides} overrides", bytes >> 20)
        }
        recomp3ds::build::Event::Note(note) => log::info!("EmblemDS setup: {note}"),
        other => log::info!("EmblemDS setup: {other:?}"),
    })
    .map_err(failed)?;
    if CANCEL.load(Ordering::Acquire) {
        return Err("Setup was stopped.".into());
    }
    let kept = code_cache::ObjectCache::open(cache)?;
    let plan = kept.plan(&c.dir, &c.sources, &toolchain(programs)?)?;
    log::info!("EmblemDS setup: {} of {} files reused from the last build, {} to compile", c.sources.len() - plan.compile.len(), c.sources.len(), plan.compile.len());
    stage(4, 0, plan.compile.len() as u32);
    let keys: HashMap<&str, &str> =
        c.sources.iter().zip(&plan.keys).filter_map(|(source, key)| Some((source.as_str(), key.as_deref()?))).collect();
    let progress = |done: usize, total: usize, compiled: Option<&str>| {
        // kept as soon as it is written: a setup that ends early starts the next one from here
        if let Some((source, key)) = compiled.and_then(|source| Some((source, *keys.get(source)?))) {
            if let Err(e) = kept.keep_object(&c.dir, source, key) {
                log::warn!("EmblemDS setup: {e}");
            }
        }
        stage(4, done as u32, total as u32);
        !CANCEL.load(Ordering::Acquire)
    };
    recomp3ds::compile::objects(&compiler, &c.dir, &plan.compile, &progress, false).map_err(failed)?;
    stage(5, 0, 0);
    let objects: Vec<PathBuf> = c.sources.iter().map(|source| c.dir.join(source).with_extension("o")).collect();
    recomp3ds::compile::shared(&compiler, &objects, &work.join("title.so")).map_err(failed)?;
    // title.so is built whether or not its objects are kept: a next build without them compiles in full
    if let Err(e) = kept.keep(&c.dir, &c.sources, &plan.keys) {
        log::warn!("EmblemDS setup: the objects of this build were not all kept, so the next build compiles more: {e}");
    }
    // the C and the objects are big and no longer needed
    let _ = std::fs::remove_dir_all(&generated);
    Ok(())
}

/// What decides the objects besides their C, for code_cache's keys: the 3dsrecomp revision (its
/// compiler flags), setup's own flags and clang's version. The kit's headers come with that clang.
fn toolchain(programs: &Path) -> Result<String, String> {
    let clang = programs.join("libexalt-clang.so");
    let output = std::process::Command::new(&clang).arg("--version").output().map_err(|e| format!("{}: {e}", clang.display()))?;
    if !output.status.success() {
        return Err(format!("The compiler that comes with EmblemDS gives no version ({}).", output.status));
    }
    let version = code_cache::compiler_version(&String::from_utf8_lossy(&output.stdout));
    Ok(format!("{}\n{}\n{version}", code_cache::RECOMP_REV, FLAGS.join(" ")))
}
