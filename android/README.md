# Building the Android front-end

The APK is assembled by `build.sh` — aapt2 + javac + d8 + zipalign + apksigner, no Gradle.
Every tool path comes from the environment, so the script works on any machine.

## Requirements

| Tool | Environment variable | Notes |
|---|---|---|
| Rust + `aarch64-linux-android` target | — | `rustup target add aarch64-linux-android` |
| Rust + `armv7-linux-androideabi` target | — | only for `ABI=armeabi-v7a` |
| JDK 21 | `JAVA_HOME` | javac, d8, apksigner |
| Platform jar | `ANDROID_JAR` | `android.jar`, the build compiles against android-12 |
| Build-tools | `BUILD_TOOLS` | aapt2, zipalign, `lib/d8.jar`, `lib/apksigner.jar` |
| NDK r27c | `NDK_BIN` | `toolchains/llvm/prebuilt/<host>/bin` |
| smali | `SMALI_JAR` | the SDL Java layer ships as smali |

Cross-compilation settings live in `.cargo/config.toml`; adjust the NDK paths there.

## Runtime assets

The engine needs its own runtime package — `lua/`, `materials/`, `shaders/`, `platform/`,
`vr_overlay/` — which is not part of this repository (18 MB binary). It comes from the GDroid APK
and is packed into the APK under `assets/`:

```bash
mkdir -p android/assets
unzip -j -o "GDroid-0.1.31.apk" "assets/runtime.zip" "assets/runtime.sha256" -d android/assets
sha256sum android/assets/runtime.zip   # must equal the content of runtime.sha256
```

`build.sh` passes `-A assets` to aapt2, and `GameActivity` verifies the archive against
`runtime.sha256` and unpacks it into `filesDir/runtime` on first launch. The engine receives that
directory as `EXTRAS_VPK_PATH` and takes a Lua root from `<dir>/lua`.

Missing this step is silent: the engine starts, reports `[GModMenu] Menu realm initialized
successfully`, renders nothing, and the screen stays black behind the cursor.

## Build

```bash
export JAVA_HOME=...            # JDK 21
export ANDROID_JAR=.../android.jar
export BUILD_TOOLS=.../build-tools/android-13
export NDK_BIN=.../ndk/toolchains/llvm/prebuilt/<host>/bin
export SMALI_JAR=.../smali.jar
cd android && bash build.sh
```

Output: `android/build/app-signed.apk`.

One ABI per APK: `ABI=armeabi-v7a bash build.sh` builds the 32-bit variant (the Rust target is
`armv7-linux-androideabi`, the native library lands under `lib/armeabi-v7a/`). The default stays
`arm64-v8a`. The two variants differ in more than machine code: the engine library sets are
per-ABI too (see the main README, section 10).

## Install and run

```bash
adb install -r -g android/build/app-signed.apk
adb shell am start -n com.opengdroid.app/.MainActivity
```

`MainActivity` is the launcher, drawn in GDroid's visual language: header, status card, Map row,
Play / Main menu / LAN and a tools column in sections. Play opens `GameActivity`, which hands the
surface to SDL and calls `LauncherMainAndroid`. The visual primitives live in `Skin.java` — palette,
status panel, rows with chevrons, cut-corner buttons, and the sub-screen scaffold.

`GameActivity` is not exported, so it cannot be started with `am start` directly. On a DeX setup
the window lives on display 2, and a plain `input tap` hits the powered-off display 0 — tap the
right display explicitly: `adb shell input -d 2 tap <x> <y>`.

The engine libraries are not bundled. `EngineLibraries` resolves them in this order: the set
downloaded into `filesDir/engine-lib` (release assets `engine-libs-0.1.31-arm64` and
`engine-libs-0.1.30-armv7`, verified by SHA-256), then the installed GDroid package
(`com.gmodvr.flat`) by absolute path, probed through `dlopen`. Without either, the Engine libraries
row downloads the set; the download also starts by itself before `GameActivity` takes the surface.

## Capturing a frame

`adb screencap` returns a black frame for the engine window: the buffer goes to a DEVICE
composition plane that compositor-side capture does not read. `GameActivity` answers a broadcast
instead and reads the surface buffer directly with `PixelCopy`:

```bash
adb shell am broadcast -a com.opengdroid.app.CAPTURE
adb pull /storage/emulated/0/Android/data/com.opengdroid.app/files/engine-frame.png
```

## Layout

```
app/
  AndroidManifest.xml   activities, permissions
  MainActivity.java     launcher: status card, Map, Play, sections of tool rows
  GameActivity.java     hosts the engine: env, fonts, runtime package, surface sizing, capture
  Skin.java             GDroid's visual primitives: palette, panel, row, cut-corner button
  EngineLibraries.java  fetches, verifies and unpacks the engine modules per ABI
  SettingsActivity.java display and controls (resolution, heap, renderer, touch)
  LocalizationActivity.java  searches the game's language tables
  AddonsActivity.java   lists .gma archives and unpacked Workshop folders
Core.java               JNI declarations for libopengdroid.so
sdl/                    SDL Java layer sources (compile-time only, for our subclasses)
sdl-smali/              the same layer as bytecode, dexed into classes2.dex
```
