//! JNI bridge for the Android front-end.
//!
//! Thin wrapper over the same logic the C ABI exposes ([`crate::ffi`]); both
//! share the JSON formatting in [`crate::api`], so a Kotlin caller and a C
//! caller always see identical results.
//!
//! The Java/Kotlin side declares these as `external` members of
//! `com.opengdroid.core.Core`; see `android/Core.kt`.

use std::path::Path;

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jint, jlong, jstring};
use jni::JNIEnv;

use crate::api;
use crate::engine;
use crate::fonts;
use crate::gma;
use crate::launch::{self, Extras, Mode, Renderer};
use crate::launch_plan::{self, Request};
use crate::localize;
use crate::renderer;
use crate::storage;
use crate::VERSION;

/// Copies a Rust string into a Java string, or null if allocation fails.
fn to_jstring(env: &mut JNIEnv, value: &str) -> jstring {
    match env.new_string(value) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn opt_jstring(env: &mut JNIEnv, value: Option<String>) -> jstring {
    match value {
        Some(v) => to_jstring(env, &v),
        None => std::ptr::null_mut(),
    }
}

/// Reads a Java string, returning `None` for null or invalid UTF-16.
fn read_string(env: &mut JNIEnv, value: &JString) -> Option<String> {
    let s = env.get_string(value).ok()?;
    Some(String::from(s))
}

fn read_bytes(env: &mut JNIEnv, value: &JByteArray) -> Option<Vec<u8>> {
    env.convert_byte_array(value).ok()
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_version<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    to_jstring(&mut env, VERSION)
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_sharedRoot<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    external_root: JString<'local>,
) -> jstring {
    let Some(root) = read_string(&mut env, &external_root) else {
        return std::ptr::null_mut();
    };
    let path = storage::shared_root(Path::new(&root));
    to_jstring(&mut env, &path.to_string_lossy())
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_buildArgs<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    game_dir: JString<'local>,
    width: jint,
    height: jint,
    fullscreen: jboolean,
    heap_mb: jint,
    renderer_id: jint,
    extras: JString<'local>,
) -> jstring {
    let Some(game_dir) = read_string(&mut env, &game_dir) else {
        return std::ptr::null_mut();
    };
    let extras_raw = read_string(&mut env, &extras).unwrap_or_default();

    let renderer = if renderer_id == 1 {
        Renderer::Vulkan
    } else {
        Renderer::OpenGlEs
    };

    let args = launch::build(
        &game_dir,
        Mode::new(width.max(0) as u32, height.max(0) as u32, fullscreen != 0),
        heap_mb.max(0) as u32,
        renderer,
        &Extras::parse(&extras_raw),
    );
    to_jstring(&mut env, &args.join(" "))
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_launchPlan<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    shared_root: JString<'local>,
    game_id: JString<'local>,
    native_lib_dir: JString<'local>,
    user_dir: JString<'local>,
    engine_content: JString<'local>,
    runtime_vpk: JString<'local>,
    cache_dir: JString<'local>,
    width: jint,
    height: jint,
    fullscreen: jboolean,
    heap_mb: jint,
    renderer_id: jint,
    extras: JString<'local>,
) -> jstring {
    let Some(shared_root) = read_string(&mut env, &shared_root) else {
        return std::ptr::null_mut();
    };
    let game_id = read_string(&mut env, &game_id).unwrap_or_else(|| "garrysmod".to_owned());
    let native_lib_dir = read_string(&mut env, &native_lib_dir).unwrap_or_default();
    let user_dir = read_string(&mut env, &user_dir).unwrap_or_default();
    let engine_content = read_string(&mut env, &engine_content).unwrap_or_default();
    let runtime_vpk = read_string(&mut env, &runtime_vpk).unwrap_or_default();
    let cache_dir = read_string(&mut env, &cache_dir).unwrap_or_default();
    let extras_raw = read_string(&mut env, &extras).unwrap_or_default();

    let request = Request {
        shared_root: Path::new(&shared_root).to_path_buf(),
        game_id,
        library_candidates: launch_plan::library_candidates(&native_lib_dir),
        user_dir: Path::new(&user_dir).to_path_buf(),
        engine_content: Path::new(&engine_content).to_path_buf(),
        runtime_vpk: Path::new(&runtime_vpk).to_path_buf(),
        cache_dir: Path::new(&cache_dir).to_path_buf(),
        mode: Mode::new(width.max(0) as u32, height.max(0) as u32, fullscreen != 0),
        heap_mb: heap_mb.max(0) as u32,
        renderer: if renderer_id == 1 {
            Renderer::Vulkan
        } else {
            Renderer::OpenGlEs
        },
        extras: Extras::parse(&extras_raw),
    };

    let json = api::launch_plan_json(&launch_plan::plan(&request));
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_engineProbe<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    library_dir: JString<'local>,
) -> jstring {
    let Some(dir) = read_string(&mut env, &library_dir) else {
        return std::ptr::null_mut();
    };
    let json = api::engine_probe_json(&engine::probe(Path::new(&dir)));
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_localizationCount<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    bytes: JByteArray<'local>,
) -> jlong {
    let Some(payload) = read_bytes(&mut env, &bytes) else {
        return -1;
    };
    match localize::parse_file(&payload) {
        Some((_, entries)) => entries.len() as jlong,
        None => -1,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_localizationLookup<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    bytes: JByteArray<'local>,
    key: JString<'local>,
) -> jstring {
    let Some(payload) = read_bytes(&mut env, &bytes) else {
        return std::ptr::null_mut();
    };
    let Some(key) = read_string(&mut env, &key) else {
        return std::ptr::null_mut();
    };
    let Some((_, entries)) = localize::parse_file(&payload) else {
        return std::ptr::null_mut();
    };
    let found = entries
        .iter()
        .find(|e| e.key == key)
        .map(|e| e.value.clone());
    opt_jstring(&mut env, found)
}

/// Reports a whole localization table as JSON: detected encoding and every entry.
///
/// Returns `{"ok":bool,"encoding":string,"count":usize,"entries":[[key,value],...]}`.
/// The table is passed as raw bytes, not text: the encoding is what this call
/// exists to determine, so decoding it in Java first would defeat the purpose.
#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_localizationReport<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    bytes: JByteArray<'local>,
) -> jstring {
    let Some(payload) = read_bytes(&mut env, &bytes) else {
        return std::ptr::null_mut();
    };
    to_jstring(&mut env, &api::localization_report_json(&payload))
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_rendererLaunch<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    files_dir: JString<'local>,
    requested: jboolean,
    device_version: jint,
) -> jstring {
    let Some(dir) = read_string(&mut env, &files_dir) else {
        return std::ptr::null_mut();
    };
    let json = api::renderer_launch_json(Path::new(&dir), requested != 0, device_version);
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_rendererClear<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    files_dir: JString<'local>,
) -> jint {
    let Some(dir) = read_string(&mut env, &files_dir) else {
        return -1;
    };
    match renderer::clear_fallback(Path::new(&dir)) {
        Ok(()) => 0,
        Err(_) => -2,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_gmaCount<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    bytes: JByteArray<'local>,
) -> jlong {
    let Some(payload) = read_bytes(&mut env, &bytes) else {
        return -1;
    };
    match gma::parse(&payload) {
        Ok(archive) => archive.entries.len() as jlong,
        Err(_) => -1,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_gmaInfo<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    bytes: JByteArray<'local>,
) -> jstring {
    let Some(payload) = read_bytes(&mut env, &bytes) else {
        return std::ptr::null_mut();
    };
    opt_jstring(&mut env, api::gma_info_json(&payload))
}

#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_gmaPathAllowed<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jint {
    let Some(path) = read_string(&mut env, &path) else {
        return -1;
    };
    i32::from(gma::is_allowed_path(&path))
}

/// Builds the engine argument vector, one argument per line.
///
/// Newline-separated rather than space-separated because content paths contain
/// spaces (`Download/Garry's Mod`) and splitting on spaces would corrupt them.
#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_launchArgsLines<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    shared_root: JString<'local>,
    width: jint,
    height: jint,
    fullscreen: jboolean,
    heap_mb: jint,
    renderer_id: jint,
    extras: JString<'local>,
) -> jstring {
    let Some(shared_root) = read_string(&mut env, &shared_root) else {
        return std::ptr::null_mut();
    };
    let extras_raw = read_string(&mut env, &extras).unwrap_or_default();

    let game_dir = Path::new(&shared_root).join(storage::GAME_DIR);
    let args = launch::build(
        &game_dir.to_string_lossy(),
        Mode::new(width.max(0) as u32, height.max(0) as u32, fullscreen != 0),
        heap_mb.max(0) as u32,
        if renderer_id == 1 {
            Renderer::Vulkan
        } else {
            Renderer::OpenGlEs
        },
        &Extras::parse(&extras_raw),
    );
    to_jstring(&mut env, &args.join("\n"))
}

/// Builds the engine environment, one `KEY=VALUE` pair per line.
#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_launchEnv<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    shared_root: JString<'local>,
    game_id: JString<'local>,
    native_lib_dir: JString<'local>,
    user_dir: JString<'local>,
    engine_content: JString<'local>,
    runtime_vpk: JString<'local>,
    cache_dir: JString<'local>,
) -> jstring {
    let Some(shared_root) = read_string(&mut env, &shared_root) else {
        return std::ptr::null_mut();
    };
    let request = Request {
        shared_root: Path::new(&shared_root).to_path_buf(),
        game_id: read_string(&mut env, &game_id).unwrap_or_else(|| "garrysmod".to_owned()),
        library_candidates: launch_plan::library_candidates(
            &read_string(&mut env, &native_lib_dir).unwrap_or_default(),
        ),
        user_dir: Path::new(&read_string(&mut env, &user_dir).unwrap_or_default()).to_path_buf(),
        engine_content: Path::new(&read_string(&mut env, &engine_content).unwrap_or_default())
            .to_path_buf(),
        runtime_vpk: Path::new(&read_string(&mut env, &runtime_vpk).unwrap_or_default())
            .to_path_buf(),
        cache_dir: Path::new(&read_string(&mut env, &cache_dir).unwrap_or_default()).to_path_buf(),
        mode: Mode::new(1280, 720, true),
        heap_mb: 1024,
        renderer: Renderer::OpenGlEs,
        extras: Extras::parse(""),
    };

    let lines = launch_plan::environment(&request)
        .into_iter()
        .map(|(k, v)| format!("{k}={v}"))
        .collect::<Vec<_>>()
        .join("\n");
    to_jstring(&mut env, &lines)
}

/// Fills the engine's font slots under the game directory.
///
/// The engine reads `platform/resource/linux_fonts/*.ttf` for the flat UI and
/// `vr_overlay/fonts/*.ttf` for the VR overlay. A retail Garry's Mod install
/// ships neither — the desktop build used the system font stack — so without
/// this every menu label renders blank while the engine still reports a healthy
/// frame rate.
///
/// Returns JSON: `{"ready":bool,"total":u32,"created":[string],
/// "present":[string],"missing":[string],"failed":[string]}`, with paths
/// relative to `game_dir`.
#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_ensureFonts<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    game_dir: JString<'local>,
) -> jstring {
    let Some(game_dir) = read_string(&mut env, &game_dir) else {
        return std::ptr::null_mut();
    };
    let report = fonts::ensure(Path::new(&game_dir));
    to_jstring(&mut env, &api::fonts_report_json(&report))
}

/// Renders the `android_settings.cfg` body the engine executes at startup.
///
/// Returns the file content as one string. The launcher used to write three
/// hard-coded lines in Java; this exposes the real generator, so the settings
/// screen and the file on disk cannot drift apart.
#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_configLines<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    fps_max: jint,
    touch_opacity_percent: jint,
    show_joystick: jboolean,
    sprint_toggle: jboolean,
    ui_scale_percent: jint,
) -> jstring {
    let body = launch::config(
        fps_max.max(0) as u32,
        touch_opacity_percent.max(0) as u32,
        show_joystick != 0,
        sprint_toggle != 0,
        ui_scale_percent.max(0) as u32,
    );
    to_jstring(&mut env, &body)
}

/// Loads the entry libraries and keeps them mapped, so SDL can use them.
///
/// Returns the same JSON as [`Java_com_opengdroid_core_Core_engineProbe`]; the
/// difference is intent: this is the real load the engine will run on, so it
/// warms every library in the directory. The engine later calls
/// `dlopen("libengine.so")` by soname, and bionic resolves those dependencies
/// only from what is already mapped.
#[no_mangle]
pub extern "system" fn Java_com_opengdroid_core_Core_loadEngineLibraries<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    library_dir: JString<'local>,
) -> jstring {
    let Some(dir) = read_string(&mut env, &library_dir) else {
        return std::ptr::null_mut();
    };
    let json = api::engine_probe_json(&engine::warm_directory(Path::new(&dir)));
    to_jstring(&mut env, &json)
}
