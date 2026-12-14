//! The app's shader precompile (ShaderPrecompile.java): zakuro_gpu::precompile
//! for an installed game, with the driver, settings and cache folder its
//! game process would have. A run loads a Vulkan driver and sets the
//! renderer's process-wide settings, so it runs in a process of its own
//! (ShaderPrecompile.Worker); `nativeCurrent` loads no driver.

use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jintArray, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use sha2::{Digest, Sha256};

use crate::settings::Advanced;

/// The run's pipelines made and their number, and whether Java asked it to stop.
static DONE: AtomicU32 = AtomicU32::new(0);
static TOTAL: AtomicU32 = AtomicU32::new(0);
static CANCEL: AtomicBool = AtomicBool::new(false);

/// Where the game keeps its caches, the pipelines among them: the app's internal storage, also for
/// a game kept on a microSD card. Android has no XDG_CACHE_HOME or HOME, which zakuro_gpu looks for.
pub(crate) fn set_cache_home(files: &Path) {
    if std::env::var_os("XDG_CACHE_HOME").is_some() {
        return;
    }
    let cache = files.join("cache");
    match std::fs::create_dir_all(&cache) {
        Ok(()) => std::env::set_var("XDG_CACHE_HOME", &cache),
        Err(error) => log::warn!("could not make {}, {error}", cache.display()),
    }
}

/// The settings a game runs with, from the player's: what this device or install can't do is
/// turned off, with a message for the player each. files: the app's internal storage.
pub(crate) fn as_run(settings: &mut Advanced, files: Option<&Path>) -> Vec<&'static str> {
    let mut changed = Vec::new();
    // The stock Qualcomm driver throws a C++ exception from pipeline creation for
    // translated vertex shaders, which Rust cannot unwind: the process aborts.
    // shortcut: "no custom driver" stands for "stock Qualcomm"; check the device name if other SoCs matter.
    if settings.safe_gpu_shaders && !settings.custom_driver && settings.shader_mode == crate::settings::ShaderMode::Gpu {
        changed.push("GPU vertex shaders crash the system driver, using Auto. Turn off the guard in Performance settings to test.");
        settings.shader_mode = crate::settings::ShaderMode::Auto;
    }
    // The game runs as if the switch were off, on the renderer's side too.
    if settings.frame_generation && !files.is_some_and(|files| zakuro_gpu::backend::framegen::shaders_ready(&files.join("lsfg"))) {
        changed.push("Frame generation is off for this game: no Lossless.dll has been imported. Import yours in Performance settings.");
        settings.frame_generation = false;
    }
    changed
}

/// Sets what the game's custom driver reads from the environment when it makes its device, which
/// happens after this. Only in a process that loads the game's driver.
pub(crate) fn set_driver_environment(settings: &Advanced) {
    // Read by Mesa when the custom driver creates its device.
    if settings.custom_driver && settings.turnip_sysmem {
        std::env::set_var("TU_DEBUG", "sysmem");
        log::info!("custom driver: TU_DEBUG=sysmem");
    }
}

fn string(env: &mut JNIEnv, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(s).map(Into::into).unwrap_or_default()
}

/// What the game process gets from GameSettings.apply: its title ID, advanced settings and custom
/// driver, and the app's folders.
struct Request {
    files: PathBuf,
    title: u64,
    settings: Advanced,
    driver_dir: PathBuf,
    driver_name: String,
    hooks: PathBuf,
}

impl Request {
    fn read(files: String, id: String, advanced: String, driver_dir: String, driver_name: String, hooks: String) -> Result<Request, String> {
        let title = (id.len() == 16).then(|| u64::from_str_radix(&id, 16).ok()).flatten().ok_or_else(|| format!("{id:?} is not a title ID"))?;
        let files = PathBuf::from(files);
        if !files.is_absolute() {
            return Err(format!("{} is not the app's folder", files.display()));
        }
        let mut settings = Advanced::parse(if advanced.is_empty() { "{}" } else { &advanced })?;
        for change in as_run(&mut settings, Some(&files)) {
            log::warn!("shader precompile: {change}");
        }
        set_cache_home(&files);
        Ok(Request { files, title, settings, driver_dir: PathBuf::from(driver_dir), driver_name, hooks: PathBuf::from(hooks) })
    }

    /// The custom driver the game loads, None for the system's.
    fn driver(&self) -> Result<Option<crate::driver::DriverSpec>, String> {
        if !self.settings.custom_driver {
            return Ok(None);
        }
        crate::driver::DriverSpec::validate(&self.driver_dir, &self.driver_name, &self.files, self.hooks.clone()).map(Some)
    }

    /// What tells the driver apart without loading it: the custom driver's library by its
    /// contents, or the system's build, which brings its driver.
    fn driver_identity(&self) -> Result<String, String> {
        match self.driver()? {
            Some(spec) => {
                let library = spec.directory.join(&spec.name);
                let bytes = std::fs::read(&library).map_err(|e| format!("Could not read the custom driver: {e}"))?;
                let digest: String = Sha256::digest(&bytes).iter().map(|byte| format!("{byte:02x}")).collect();
                Ok(format!("custom:{digest}"))
            }
            None => Ok(format!("system:{}", crate::platform::system_property(c"ro.build.fingerprint").unwrap_or_default())),
        }
    }
}

/// Precompiles the game's shaders; one sentence for the player on what was done.
fn run(request: &Request) -> Result<String, String> {
    let game = request.settings.renderer_options();
    zakuro_gpu::backend::set_renderer_options(zakuro_gpu::precompile::options(game));
    set_driver_environment(&request.settings);
    let driver_identity = request.driver_identity()?;
    let spec = request.driver()?;
    // declared before the device, so the library outlives every Vulkan object
    let driver = crate::driver::Driver::load(spec.as_ref())?;
    let device = zakuro_gpu::precompile::device(driver.entry.clone())?;
    let mut progress = |done: usize, total: usize| {
        TOTAL.store(total as u32, Ordering::Relaxed);
        DONE.store(done as u32, Ordering::Relaxed);
    };
    let outcome = zakuro_gpu::precompile::run(device, request.title, game, &driver_identity, &CANCEL, &mut progress)?;
    log::info!("shader precompile of {:016X}: {outcome:?}", request.title);
    if outcome.already {
        return Ok("This game's shaders are already precompiled for this graphics driver.".to_owned());
    }
    let shared = outcome.pipelines.saturating_sub(outcome.recorded);
    let seconds = outcome.seconds.round().max(1.0);
    Ok(match outcome.recorded {
        0 => format!("Precompiled the {shared} shaders every game uses in {seconds} s. The shaders of this game's own scenes compile the first time each one appears, and are kept for next time."),
        recorded => format!("Precompiled {} shaders in {seconds} s: {recorded} from your earlier play and {shared} that every game uses. Scenes you haven't played yet still compile their shaders the first time they appear.", outcome.pipelines),
    })
}

/// Blocking; ShaderPrecompile.Worker's thread. Throws IOException with a message for the player.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_io_github_zakuro_android_ShaderPrecompile_nativeRun<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    files: JString<'a>,
    id: JString<'a>,
    advanced: JString<'a>,
    driver_dir: JString<'a>,
    driver_name: JString<'a>,
    hooks: JString<'a>,
) -> jstring {
    crate::platform::init_log();
    let [files, id, advanced, driver_dir, driver_name, hooks] =
        [&files, &id, &advanced, &driver_dir, &driver_name, &hooks].map(|s| string(&mut env, s));
    CANCEL.store(false, Ordering::Relaxed);
    DONE.store(0, Ordering::Relaxed);
    TOTAL.store(0, Ordering::Relaxed);
    // a panic must not leave this function, it would take the process down without a word
    let result = std::panic::catch_unwind(|| Request::read(files, id, advanced, driver_dir, driver_name, hooks).and_then(|request| run(&request)))
        .unwrap_or_else(|_| Err("Precompiling the shaders failed unexpectedly; the diagnostic log has the details.".to_owned()));
    match result {
        Ok(sentence) => env.new_string(sentence).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
        Err(error) => {
            log::error!("shader precompile: {error}");
            let _ = env.throw_new("java/io/IOException", error);
            std::ptr::null_mut()
        }
    }
}

/// Whether a run would have nothing to do; loads no driver. Throws IOException when it can't tell.
#[no_mangle]
pub extern "system" fn Java_io_github_zakuro_android_ShaderPrecompile_nativeCurrent<'a>(
    mut env: JNIEnv<'a>,
    _: JClass<'a>,
    files: JString<'a>,
    id: JString<'a>,
    advanced: JString<'a>,
    driver_dir: JString<'a>,
    driver_name: JString<'a>,
    hooks: JString<'a>,
) -> jboolean {
    crate::platform::init_log();
    let [files, id, advanced, driver_dir, driver_name, hooks] =
        [&files, &id, &advanced, &driver_dir, &driver_name, &hooks].map(|s| string(&mut env, s));
    let result = std::panic::catch_unwind(|| {
        let request = Request::read(files, id, advanced, driver_dir, driver_name, hooks)?;
        Ok(zakuro_gpu::precompile::current(request.title, request.settings.renderer_options(), &request.driver_identity()?))
    })
    .unwrap_or_else(|_| Err("Checking the precompiled shaders failed unexpectedly; the diagnostic log has the details.".to_owned()));
    match result {
        Ok(current) => if current { JNI_TRUE } else { JNI_FALSE },
        Err(error) => {
            let _ = env.throw_new("java/io/IOException", error);
            JNI_FALSE
        }
    }
}

/// [pipelines made, of how many]
#[no_mangle]
pub extern "system" fn Java_io_github_zakuro_android_ShaderPrecompile_nativeProgress<'a>(env: JNIEnv<'a>, _: JClass<'a>) -> jintArray {
    let values = [DONE.load(Ordering::Relaxed) as i32, TOTAL.load(Ordering::Relaxed) as i32];
    match env.new_int_array(2) {
        Ok(array) => {
            let _ = env.set_int_array_region(&array, 0, &values);
            array.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

/// Stops the run at the next pipeline, keeping what it made.
#[no_mangle]
pub extern "system" fn Java_io_github_zakuro_android_ShaderPrecompile_nativeCancel<'a>(_: JNIEnv<'a>, _: JClass<'a>) {
    CANCEL.store(true, Ordering::Relaxed);
}
