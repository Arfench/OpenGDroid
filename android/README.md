# Building the Android front-end

The APK is assembled by `build.sh` — aapt2 + javac + d8 + zipalign + apksigner, no Gradle.
Every tool path comes from the environment, so the script works on any machine.

## Requirements

| Tool | Environment variable | Notes |
|---|---|---|
| Rust + `aarch64-linux-android` target | — | `rustup target add aarch64-linux-android` |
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

## Install and run

```bash
adb install -r -g android/build/app-signed.apk
adb shell am start -n com.opengdroid.app/.MainActivity
```

`MainActivity` is the diagnostic screen. Its «Запустить движок» button opens `GameActivity`, which
hands the surface to SDL and calls `LauncherMainAndroid`.

`GameActivity` is not exported, so it cannot be started with `am start` directly. On a DeX setup
the window lives on display 2, and a plain `input tap` hits the powered-off display 0 — tap the
right display explicitly: `adb shell input -d 2 tap <x> <y>`.

The engine libraries are not bundled: they are loaded from the installed GDroid package
(`com.gmodvr.flat`) by absolute path, so that package has to be installed.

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
  MainActivity.java     diagnostic screen: content root, command line, renderer, launch button
  GameActivity.java     hosts the engine: env, fonts, runtime package, surface sizing, capture
Core.java               JNI declarations for libopengdroid.so
sdl/                    SDL Java layer sources (compile-time only, for our subclasses)
sdl-smali/              the same layer as bytecode, dexed into classes2.dex
```
