# OpenGDroid

> **Experimental branch.** Test-only work in progress, not a release. The stable state lives on
> `main`.

Open-source Rust reimplementation of the [GDroid](https://github.com/tinsarfal/GDroid) Android
launcher — the unofficial Source-engine / Garry's Mod port for Android.

The goal is a clean-room Rust core with an Android front-end, built as an APK, that keeps
compatibility with the existing GDroid content layout and launch arguments.

**Current state: the engine runs on a real device, renders the Garry's Mod main menu and plays a
map (`gm_construct`, sandbox gamemode) at ~60 fps.**

Русская версия — в разделе [Русский](#русский) ниже.

---

# English

## What works today

| Area | State |
|---|---|
| Rust core (`storage`, `launch`, `localize`, `renderer`, `gma`, `engine`) | done, 64 host tests, clippy clean |
| Android APK (aapt2 + d8 + apksigner, no Gradle) | builds and installs |
| Engine start on device | menu renders, map loads, gameplay runs |
| Frame capture for visual checks | works via `PixelCopy` broadcast |

Verified on a Samsung SM-S711B (Android 14, arm64-v8a, Mali-G76): `gm_construct` loads in
23.4 s from process start, the `sandbox` gamemode initialises in both realms, and the
first-person view holds 59.8 fps.

## Why this exists

Analysis of the original 0.1.31 build found a set of concrete, fixable issues that this project
addresses by design:

1. **Localization is broken.** Every `*_english.txt` file is UTF-16LE, but the parser reads it as
   UTF-8, so all 11 tables load with zero entries. `localize` detects the BOM and decodes
   correctly, so translated strings actually appear.
2. **Renderer selection is manual.** Vulkan is only used if the user types
   `-sourcevr_native_vulkan` into the launch arguments. Here the choice is modelled in the type
   system (`Renderer`) and can be resolved automatically from device capability.
3. **Steam's C API is a stub.** `libsteam_api.so` in the original is an 8.9 KB shim; the real
   authentication lives in the Java layer. This project keeps that boundary explicit rather than
   pretending the C API works.
4. **Storage policy silently blocks writes.** Paths like `cfg/touch.cfg` are rejected at runtime.
   `storage` centralises path resolution so these cases can be handled in one place.

## Layout

```
src/
  lib.rs         crate root, version
  storage.rs     external-storage path resolution
  launch.rs      engine argument + config generation
  launch_plan.rs the full launch contract: env vars, argv, readiness check
  engine.rs      dlopen of the entry libraries, dependency warm-up
  fonts.rs       fills the engine's font slots from the game's own Roboto
  renderer.rs    Vulkan/GLES selection with crash-marker fallback
  localize.rs    localization parsing with encoding detection
  gma.rs         Garry's Mod addon archive parsing + content whitelist
  jni_bridge.rs  JNI surface for the Android layer
  ffi.rs         C ABI surface
  api.rs         shared entry points used by both bridges
android/
  build.sh           APK assembly: aapt2 + javac + d8 + zipalign + apksigner
  README.md          build environment, runtime asset step, install/run, capture
  app/
    MainActivity.java  launcher: GDroid-style status card, Play, sections of tool rows
    GameActivity.java  hosts the engine: env, fonts, runtime package, surface sizing, capture
    Skin.java          the original's visual primitives: palette, panel, row, cut-corner button
    SettingsActivity.java  launch arguments, resolution, heap, renderer, startup config
    LocalizationActivity.java  reads the game's tables, shows the detected encoding
    AddonsActivity.java  lists .gma archives and unpacked Workshop folders
    EngineLibraries.java  fetches, verifies and unpacks the engine modules on demand
  Core.java          JNI declarations for libopengdroid.so
  sdl/               SDL Java layer sources (compile-time only)
  sdl-smali/         the same layer as bytecode, dexed into classes2.dex
.cargo/
  config.toml    Android cross-compilation (NDK clang)
tests/
  device_smoke.c     on-device smoke test for the built .so
  device_real_file.c parses a real UTF-16LE table from the device
  device_features.c  renderer selection + GMA parsing on device
```

## What was built, in order

### 1. Rust core

- `storage` — resolves the content root the way GDroid does (`/sdcard/srceng`, `Download/srceng`,
  emulator shared folders, then the directory that actually holds a game), and prefers a
  directory that really contains `garrysmod/gameinfo.txt` over an empty `srceng` stub.
- `launch` — builds the engine command line: `-game`, `-steam`, `-nouserclip`, `-novid`,
  `-hushasserts`, `-mobile`, `-heapsize`, `-fullscreen`, `-w`/`-h`, `+exec android_settings.cfg`,
  then user extras last so they can override defaults.
- `localize` — parses Source localization tables and **handles the UTF-16LE BOM** the original
  launcher ignores.
- `renderer` — Vulkan/GLES selection as a type, with the original's crash-marker protocol so a
  Vulkan crash falls back to GLES on the next launch instead of looping.
- `gma` — Garry's Mod addon archive parsing plus a content whitelist that rejects engine
  libraries and path traversal.
- `launch_plan` — the full contract the engine is started with: the fifteen environment
  variables the original launcher sets (`APP_DATA_PATH`, `VALVE_GAME_PATH`, `APP_LIB_PATH`,
  `APP_MOD_LIB`, `SOURCEVR_GAME`, `SOURCE_GAME`, `SOURCEVR_SHARED_CONTENT_PATH`,
  `SOURCEVR_WRITE_GAME_PATH`, `EXTRAS_VPK_PATH`, `LANG`, `SDL_ANDROID_TRAP_BACK_BUTTON`,
  `GMOD_FLAT_VULKAN_CACHE`, `GMOD_FLAT_TEXTURE_CACHE`, `TMPDIR`, `SQLITE_TMPDIR`), the argument
  vector, and a readiness check that names what is missing instead of failing silently.

### 2. Cross-build and native loading

- Android cross-build for `aarch64-linux-android` and `armv7-linux-androideabi` via NDK r27c.
  `.cargo/config.toml` invokes `clang.exe` directly with an explicit `--target`/`--sysroot`,
  because the NDK's `*.cmd` wrappers mangle linker arguments on Windows.
- `engine` — the entry libraries are really loaded with `dlopen`, and bionic's
  first-missing-dependency errors are resolved by mapping the named dependency with
  `RTLD_GLOBAL` and retrying.
- `engine::warm_directory` — every `lib*.so` in the engine directory is mapped up front, so the
  engine's own later `dlopen("libengine.so")` by soname resolves its `DT_NEEDED` from what is
  already resident.

### 3. Android front-end

- APK is assembled by `android/build.sh` — aapt2, javac, d8, zipalign, apksigner. No Gradle.
  The SDL Java layer is taken as bytecode (`sdl-smali`) from the original APK and dexed into
  `classes2.dex`, because the build-tools d8 in use crashes on anonymous classes compiled by a
  modern javac.
- `MainActivity` — launcher in GDroid's visual language: header, status card (READY with a green
  edge once the launch plan resolves), Map row, Play / Main menu / LAN, and a tools column in
  sections (Engine libraries, Mod manager, Write android_settings.cfg, Localization,
  Display & controls, Diagnostics, Refresh checks). `Skin` holds the palette and primitives the
  original draws its screens from — the same colours, condensed headings, hairlines, rows with
  chevrons and the cut-corner button. Diagnostics stay in logcat and in the Diagnostics dialog.
- `GameActivity` — separate activity on purpose: entering the engine hands the surface and the
  main loop to SDL, so a failure there must not take the diagnostic screen with it. It sets the
  environment, provisions fonts, unpacks the runtime package, sizes the surface and calls
  `LauncherMainAndroid`.
- Engine libraries are **not bundled**: they are loaded from the installed GDroid package
  (`com.gmodvr.flat`) by absolute path, which is why `QUERY_ALL_PACKAGES` and a `<queries>` entry
  are declared.

### 4. Fonts

The engine looks for `platform/resource/linux_fonts/*.ttf` and `vr_overlay/fonts/*.ttf`. A retail
Garry's Mod install ships neither — the desktop build used the system font stack, so those files
never entered the distribution. On Android there is no such fallback, and the failure is silent:
healthy fps, every menu label blank.

`src/fonts.rs` fills all 15 slots (5 names × 3 directories) from
`garrysmod/resource/fonts/Roboto-*.ttf`, falling back to `/system/fonts/Roboto-*.ttf` and
`/system/fonts/DroidSans*.ttf`.

### 5. The black screen: two faults

The engine started, loaded all 35 libraries, reported a healthy 59 fps — and the screen showed a
black frame with a cursor. Two independent causes, both of which looked like a working engine.

**a) The surface was never sized to the video mode.** `liblauncher.so` calls back into Java
through JNI:

```java
public static void engineVideoMode(int width, int height)
```

`GameActivity` did not have that method. The engine logged `ANDROID_FLAT_PRESENT: engine video
mode 1280x720; launcher could not be told`, kept the EGL surface at the full window size
(2164x864) and drew 1280x720 into a corner. Only the first frame reached the compositor, so the
screen froze on it.

The fix implements the callback and mirrors the original's `WindowBuffer.fixedSize` logic: if the
engine's video mode is smaller than the display, pin the SurfaceView buffer to the mode and let
the compositor scale it. The buffer is also pinned in `onCreate`, before the SDL thread starts,
because the callback only arrives once the engine is already running — by then the EGL surface
exists at the wrong size.

Result: `SDL window 2280x1080, EGL surface 1280x720; presenting to the surface size`.

**b) The runtime package was missing.** The engine mounts `EXTRAS_VPK_PATH` as an extra GAME
search path and takes a Lua root from `<path>/lua`. The launcher pointed at `files/runtime.zip`,
which never existed. The menu Lua realm then came up with **three** roots instead of four:

```
[GLua] 3 Lua roots:                         [GLua] 4 Lua roots:
  .../garrysmod/addons/.../lua/               .../garrysmod/addons/.../lua/
  .../garrysmod/lua/                          .../garrysmod/lua/
  .../garrysmod/gamemodes/                    .../garrysmod/gamemodes/
                                              .../files/runtime/lua/     <- missing
[GModMenu] Menu realm initialized successfully.   (identical - the failure is silent)
```

The menu initialised, reported success and rendered nothing.

The fix ships `assets/runtime.zip` (18 MB: `lua/`, `materials/`, `shaders/`, `platform/`,
`vr_overlay/`) plus `assets/runtime.sha256` inside the APK, verifies the archive against that
hash and unpacks it into `filesDir/runtime`, which is handed to the engine as `EXTRAS_VPK_PATH`.
`aapt2 link -A assets` packs the files.

### 6. Launching a map, and capturing frames

- `GameActivity` used to pass an empty extras string, so the engine could only ever reach the
  main menu. Arguments now come from an `extras` intent extra, falling back to the `launch_args`
  preference. `MainActivity` forwards its own extra, and an `autostart` boolean skips the button
  press:

  ```bash
  adb shell am start -n com.opengdroid.app/.MainActivity \
      --ez autostart true --es extras "+map gm_construct"
  ```

  `GameActivity` is not exported — it cannot be targeted directly, and that blocking is what
  keeps the engine surface off other apps.

- `adb screencap` returns a black frame for the engine window: the buffer goes to a DEVICE
  composition plane that compositor-side capture does not read. `GameActivity` answers the
  `com.opengdroid.app.CAPTURE` broadcast instead and reads the surface buffer directly with
  `PixelCopy`, writing one frame to `Android/data/com.opengdroid.app/files/engine-frame.png`.
  Two identical `md5sum`s were what proved the screen really was frozen and not just a capture
  artefact.

### 7. Settings

The launcher used to hard-code 1280x720, a 1024 MB heap and OpenGL ES, and wrote three lines of
`android_settings.cfg` in Java. Both are now settings the user owns.

`SettingsActivity` persists width, height, heap, renderer, user extras, `fps_max`, touch opacity,
joystick, sprint toggle and UI scale in the `settings` preferences. `GameActivity` reads them when
it builds the command line, so the resolution and renderer it launches with are the ones on
screen — verified in the log line `режим 1280x720, heap 1024 МБ, рендерер OpenGL ES`.

The config body is **not** assembled in Java. `Core.configLines` exposes the Rust core's
`launch::config` over JNI — the generator the host tests already cover. Duplicating the format in
Java is how the file on disk and the screen drift apart; the previous writer produced three keys,
the core produces six.

### 8. Localization

The defect this project exists to fix was still unreachable from the app: the core handled the
UTF-16LE BOM and the host tests covered it, but no screen read the tables, so nothing proved the
fix on real content.

`Core.localizationReport` exposes a whole parsed table over JNI as
`{"ok":bool,"encoding":string,"count":usize,"entries":[[key,value],...]}`. Entries are pairs, not
an object: Source tables repeat keys in practice and an object shape would silently drop the
duplicates. The table is passed as **raw bytes** — the encoding is what the core determines, so
decoding in Java first would defeat the purpose.

`LocalizationActivity` reads the tables, shows the detected encoding and entry count per file, and
looks a key up across all of them.

Two facts about the data came out of running it against real content, and both were wrong guesses
first:

- Keys are stored **without** the leading `#` the engine passes when resolving a token
  (`"HL2_Chapter1_Title"`, looked up as `#HL2_Chapter1_Title`), so the lookup strips it.
- Not every token the engine references exists in these tables — `#Valve_Hud_SUIT` appears in the
  engine's own log yet is absent from all five files, so the default key is one that is really
  present.

Verified on SM-S711B: five tables, 351 entries, and
`HL2_Chapter1_Title -> POINT INSERTION (hl2_english.txt)`.

### 9. Addons

`gma` parsing existed in the core and was reachable over JNI, but nothing in the app used it, so a
rejected archive would only have surfaced as content that silently failed to mount.

`AddonsActivity` handles both shapes an install actually has, because this device uses both:

- a **`.gma` archive**, parsed by `Core.gmaInfo` — title, author, versions, and how many of the
  archive's paths the whitelist accepts or rejects;
- an **unpacked Workshop directory** with a `workshop.json`, which is what a Workshop download
  produces. The core has nothing to parse for this shape, so the screen reads that file directly.

Only the summary is shown: titles, sizes and the whitelist verdict. The question the screen answers
is "what is installed and is any of it rejected", not "browse the contents".

Verified on SM-S711B against both branches at once: the installed Workshop folder plus a probe
archive built with two paths that must be rejected (`lua/bin/gmod_probe_linux.dll` and
`../../escape.txt`). The screen reported `архивов 1, каталогов 1, отвергнуто путей 2` — exactly the
two planted paths.

### 10. Running without root: fetching the engine libraries

The engine modules are not part of this APK. They were loaded from the installed GDroid package by
absolute path, which works only while the platform lets this process map files out of another
package's `nativeLibraryDir` — on a device without root the loader refuses, and the launch died
inside `dlopen` with a message that names nothing useful. In practice the app could not run on a
non-rooted phone at all.

The libraries are now published as release assets and kept in the app's own `filesDir`:
`engine-libs-0.1.31-arm64` (34 files, 69.1 MiB raw, 30.2 MiB zipped) and
`engine-libs-0.1.30-armv7` (35 files, 60.3 MiB raw — the same modules plus the `libaaudio.so` stub
that the API 25 patch added). `dlopen` of a file under the app home directory is permitted on every
supported API level; only `execve` is restricted from Android 10 on, and that is not what the
loader does.

`EngineLibraries` implements the whole path:

- fetches over HTTPS, following GitHub's redirect to the CDN (the URL 302s to a signed host, so
  redirects are followed by hand rather than left to the platform);
- verifies the archive against the SHA-256 published in the release body — a substituted archive is
  rejected before anything is unpacked;
- unpacks into a sibling `.pending` directory and renames it into place, so an interrupted run
  never leaves a half-populated set that would look complete to a size check;
- checks every member by name and size against a manifest, which is also what "complete" means on
  each later start: hashing 72 MB per launch would cost more than the launch saves;
- sets the executable bit on each file, without which `dlopen` fails with `EACCES`;
- refuses to download when there is no set for this process: the two archives are per-ABI, and
  the choice is made by `Process.is64Bit()`, not by `SUPPORTED_ABIS` — an arm64 phone running this
  app in a 32-bit process still lists `arm64-v8a` there, and the wrong set would be accepted only
  to be refused by the loader with "is 64-bit instead of 32-bit".

Resolution order is downloaded set → GDroid's directory, probed through `dlopen` rather than
assumed present (a directory can list fine and still be refused). This order has to be the same
everywhere in one process: the two directories hold files with the same sonames, and once one copy
is mapped the loader resolves the other against it — probing GDroid's directory after the
downloaded set was loaded reported a symbol as missing that is plainly present in the file.
`GameActivity` downloads before SDL takes the surface, so the failure is reported with a reason
instead of after the window is gone. `MainActivity` shows how many of the set's files are present
and whether the loader accepts them, with a button to fetch them, and names the source it picked.

Verified on SM-S711B with the downloaded set as the only source: 34/34 files on arm64, 35/35 on
armv7, the set survives an APK update, the engine logs `LoadLibrary` paths under
`files/engine-lib`, `gm_construct` loads in 15.6 s (arm64) and 19.6 s (armv7) and the map runs.

On armv7 the loader also taught us something worth keeping: bionic's `RTLD_*` values on LP32 are
not the LP64 ones (`RTLD_NOW=0x00000`, `RTLD_GLOBAL=0x00002`), so the LP64 pair fails with
"invalid flags to dlopen: 0x102". `engine.rs` now picks the constants by target pointer width.

## Verified on device

Samsung SM-S711B, Android 14 (API 34), arm64-v8a, Mali-G76, GL ES 3.2.

```
Vulkan: 1.1+ (4198400)          renderer: {"vulkan":false,"notice":null}
34 engine libraries loaded      LauncherMainAndroid found
fonts: ready, 15/15 present     runtime unpacked, 286 files
SDL window 2280x1080, EGL surface 1280x720
[GLua] 4 Lua roots (incl. files/runtime/lua)
[GModMenu] Menu realm initialized successfully     -> main menu renders
gm_construct.bsp, gamemode sandbox
[loadtime] LOAD TOTAL (map->first frame) 23396 ms
FLAT_FRAMES: 59.8 fps, frame p50 17.0 ms, work p50 8.5 ms
```

The same build as armeabi-v7a (`ABI=armeabi-v7a`), verified in a 32-bit process on the same
device: 35 libraries loaded (34 + `libaaudio.so` stub), `gm_construct` loads in 19.6 s, the frame
shows the map with HUD and the gravity gun.

## C ABI

The library builds as a `cdylib` exposing a small C surface, so the Android front-end can call it
through JNI or directly from C:

| Function | Purpose |
|---|---|
| `opengdroid_version()` | Static version string (do not free) |
| `opengdroid_shared_root(external_root)` | Resolved content root, caller frees |
| `opengdroid_build_args(game_dir, w, h, fullscreen, heap_mb, renderer, extras)` | Engine command line, caller frees |
| `opengdroid_localization_count(bytes, len)` | Number of entries, `-1` on decode failure |
| `opengdroid_localization_lookup(bytes, len, key)` | Value for key, caller frees, null if absent |
| `opengdroid_renderer_launch(files_dir, requested, device_version)` | JSON `{"vulkan":bool,"notice":...}`, caller frees |
| `opengdroid_renderer_clear(files_dir)` | Clears the fallback marker: `0` ok, `-1` bad arg, `-2` I/O |
| `opengdroid_gma_count(bytes, len)` | Files in a `.gma`, `-1` if not a plain archive |
| `opengdroid_gma_info(bytes, len)` | JSON metadata incl. allowed/rejected counts |
| `opengdroid_gma_path_allowed(path)` | `1` allowed, `0` rejected, `-1` bad arg |
| `opengdroid_string_free(ptr)` | Releases any string returned above |

All strings cross the boundary as NUL-terminated UTF-8. `renderer` is `1` for Vulkan, anything
else for OpenGL ES.

## Building

Requirements: Rust stable with the Android targets, NDK r27c, JDK 21, build-tools, an
`android.jar`, and a smali jar.

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi
cargo test                      # host tests
cargo build --release --target aarch64-linux-android
```

The APK needs the engine's runtime package, which is not tracked in this repository:

```bash
mkdir -p android/assets
unzip -j -o "GDroid-0.1.31.apk" "assets/runtime.zip" "assets/runtime.sha256" -d android/assets
sha256sum android/assets/runtime.zip   # must equal the content of runtime.sha256
```

Then:

```bash
export JAVA_HOME=...            # JDK 21
export ANDROID_JAR=.../android.jar
export BUILD_TOOLS=.../build-tools/android-13
export NDK_BIN=.../ndk/toolchains/llvm/prebuilt/<host>/bin
export SMALI_JAR=.../smali.jar
cd android && bash build.sh     # -> android/build/app-signed.apk
```

Full details, including the display-2 caveat on DeX, are in [android/README.md](android/README.md).

## Testing

```bash
cargo test
```

64 host tests cover BOM detection, UTF-16LE decoding (including the case the original launcher
fails), argument assembly, renderer token detection, extras parsing, heap clamping, environment
assembly and path resolution.

## Compatibility notes

Content layout matches GDroid, so an existing install keeps working:

- Content root: first existing of `/sdcard/srceng`, `Download/srceng`, emulator shared folders.
- Game content is often a symlink: `<app files>/custom-content-garrysmod` ->
  `/sdcard/Download/Garry's Mod`.
- Launch arguments are read from the `launch_args` setting and passed through verbatim, so
  `+map`, `+connect` and `-sourcevr_native_vulkan` behave as before.

## Networking notes: joining a PC Garry's Mod server

Checked against a PC install of Garry's Mod 2026.12.11 (x86-64, exe build 10261, Network
version 2026.04.29, protocol version 24) and its listen server (`gmod.exe`, map
`gm_flatgrass`, UDP 27016, 192.168.1.2 in the local network). Phone: Samsung SM-S711B
(Android 14, arm64-v8a).

What the GDroid 0.1.31 engine (`libengine.so`, arm64) does, from disassembly:

- The built-in protocol is **27**: the `version` command prints 27, and the `m_nProtocol` field
  (`[x19,#0x168]`) is set to 27 in the client-state constructor and in `Connect()`.
- In the challenge handler the client reads the server's `authprotocol`. For `PROTOCOL_STEAM`
  (3) it switches `m_nProtocol` to **24** — the retail PC protocol — and logs
  `[RetailSteam] sent connect: protocol=24 version=... secure=...`. For hashed-CD-key auth it
  stays at 27.
- The retail path carries a class-table schema check: `[RetailTables] advertising %d classes,
  CRC %08x` / `[RetailTables] loaded %d classes and %d tables, schema CRC %08x`. The build
  expects 250 classes and warns `Retail server class schema is incompatible: server has %d
  classes; this build supports %d. Update the retail schema for this server version.` It also
  mounts server Lua: `[RetailLua] verified and mounted %u server Lua files (%u bytes) before
  realm startup`.
- The server side (`CBaseServer::CheckProtocol`) accepts only protocol 27 and rejects anything
  else with the old/new-version message — a GDroid-hosted server will not accept a PC client at
  protocol 24.
- The `engine/_port/se` tree is nillerusr's source-engine with `PROTOCOL_VERSION 25` and no
  retail/GModNet code, so it is not the Android Garry's Mod engine and building it does not
  reproduce GDroid's behaviour.

What happened on the device:

1. Windows Firewall (default inbound block) dropped the phone's UDP to 27016: the client only
   said `Connection failed after 4 retries`. Adding an inbound allow rule for UDP
   27015/27016/27005/27020 fixed the path.
2. Launching this launcher with
   `adb shell am start -n com.opengdroid.app/.MainActivity --ez autostart true --es extras '+connect 192.168.1.2:27016'`
   reaches `Connecting to 192.168.1.2:27016...`, takes the protocol-24 retail path, then logs
   `Steam authentication bridge unavailable` and disconnects. The engine calls the Java class
   `com.sourcevrport.platform.GModSteamAuth`; it ships in GDroid's APK (with JavaSteam) but not
   in this launcher, so the Steam ticket step is missing here.
3. GDroid 0.1.31's own "LAN MULTIPLAYER -> JOIN BY IP" only appends `+connect` if the saved
   `launch_args` do not already contain `+map`/`+load`/`+connect` (`LaunchArguments.build`).
   With the stored `-sourcevr_native_vulkan +map gm_construct`, JOIN launched a local
   `gm_construct` game instead. Setting launch arguments to
   `-sourcevr_native_vulkan +connect 192.168.1.2:27016` and pressing PLAY put
   `+connect 192.168.1.2:27016` on the command line; the engine then logged
   `Disconnected: Sign in to Steam in the launcher and remember the session to join Steam
   servers.` (`Host_Disconnect ... reason='Steam authentication failed'`).
4. That message comes from `GModSteamSession.logOn`: no saved Steam identity is present
   (`SteamIdentityProvider.savedIdentity()` is null), so no auth ticket is issued. Signing in to
   Steam in GDroid's launcher ("Download from Steam") and keeping the session is required to
   join a Steam-authenticated server like this one.

### Packet-level check of the handshake

A raw UDP probe against the same listen server (192.168.1.2, UDP 27015) reproduced the whole
`C2S_CONNECT` exchange and pinned down what the retail server accepts:

- Protocol constant: `CBaseServer::CheckProtocol` in `bin/win64/engine.dll` is `cmp r8d, 0x18`
  (24). Above 24 the answer is `#GameUI_ServerRejectOldProtocol`, below 24
  `#GameUI_ServerRejectNewProtocol`. Sending 24 passes; 25, 26 and 27 are rejected. The GDroid
  retail path (24) therefore matches the PC server, the built-in 27 does not.
- Challenge: `A2S_GETCHALLENGE` (`'q'`) plus a long clientChallenge returns `'A'`, magic
  `0x5a4f4933` (offset 5), challengeNr (9), clientChallenge (13), authProtocol (17) — all fields
  little-endian. Taking the value from an `A2S_PLAYER` (`'U'`) reply instead gave
  `#GameUI_ServerRejectBadChallenge`.
- `C2S_CONNECT` (`'k'`) body, in order: long protocol (24), long authProtocol (3), long
  challengeNr, long clientChallenge, long token `0xA2B0CDE7`, string name, string password,
  string productVersion, then — only for authProtocol 3 — a `short` key length (≤ 0x800) and
  that many key bytes. Verified by dropping each piece: no token →
  `#GameUI_ServerRejectOldVersion`, key without the length prefix →
  `#GameUI_ServerRejectBadSteamKey`, wrong protocol → `#GameUI_ServerRejectOldProtocol`.
- productVersion must equal `steam.inf` `PatchVersion` (`2026.04.29`): a smaller string is
  rejected with `#GameUI_ServerRejectOldVersion`, a greater one with
  `#GameUI_ServerRejectNewVersion`.
- `#GameUI_ServerRejectOldVersion` (string at `0x1803cf7d0`, referenced at `0x18016f2d9` and
  `0x18016f3cd`) is used for two different failures: a challenge CRC32 mismatch and an older
  productVersion. Seeing it in a client log does not by itself mean "protocol too new".
- With protocol 24, the right challenge, token, version and a 32-byte key, the listen server
  answered `#GameUI_ServerRejectServerFull`: everything up to the free-client-slot lookup passed,
  including the key length. That lookup comes before the Steam auth check, so this probe says
  nothing about whether a ticket would be accepted.
- Where `authprotocol` comes from: the `CBaseServer` vtable starts at `0x1803ca478` (an RTTI
  pointer sits right before it), `ReplyChallenge` is slot `0x1e0` (`0x18016fac0`) and it calls
  slot `0x1a8` = `GetChallengeNr` (`0x18016d040`, CRC32 of `(ip << 32) + m_CurrentRandomNonce`,
  nonce at `[this + 0x16c]`) and slot `0x1b0` = `GetChallengeType` (`0x18016d0a0`). The latter
  returns 3 (`PROTOCOL_STEAM`) when `0x1801c2370()` is true, or the Steam context from
  `SteamInternal_ContextInit` is non-null, or `vtable[0xb0]` is true; otherwise 2
  (`PROTOCOL_HASHEDCDKEY`). The listen server takes the `3` branch.
- `sv_lan` is a dead end in retail: the string sits at `0x180399bec`, but no absolute qword or
  RIP-relative reference to it exists anywhere in `engine.dll`. `AllowDebugDedicatedServerOutsideSteam()`
  is compile-time (`#define` in the SDK tree), so no server-side flag switches `authprotocol`
  to 2 — a PC Garry's Mod server always answers 3.
- After a valid `C2S_CONNECT` with a bogus 32-byte key the server replies `S2C_CONNECTION`
  (`'B'` + echoed clientChallenge + `0000000000\0`) and then, for 20 s, repeats a 20-byte
  connectionless `'B'` packet about once a second plus netchannel packets (17 bytes, 4-byte
  sequence 1, 2, 3 …, containing the challenge and `0x00ecd420`) — and never kicks. So the
  ticket is not validated at the connect stage; the slot stays open waiting for the client.
- The 32-byte "key" is parsed right at connect: an all-zero key is rejected with
  `Bad SteamID` (reject format: `\xff\xff\xff\xff` `'9'` + echoed clientChallenge + message),
  while 32 random non-zero bytes pass to `S2C_CONNECTION`. The name and the clientChallenge do
  not affect the outcome — only the key bytes do. So a structurally valid SteamID inside the
  key is required, i.e. a real Steam ticket.

### Fake SteamID ticket (patched APK)

The ticket step can be satisfied without a Steam login by patching GDroid's own APK:

- apktool decode of `GDroid-0.1.31.apk`; in `com.sourcevrport.platform.GModSteamAuth` the method
  `ticket()[B` was replaced with a hardcoded 40-byte array (`00 4c 5e 02 01 00 10 01 …`, the
  first eight bytes a SteamID64 in little-endian, the rest arbitrary) instead of calling
  JavaSteam. The APK was rebuilt, signed with a self-signed keystore and installed on the phone.
- With that APK the phone joined the PC listen server (UDP 27015) and played for about six
  minutes: `[RetailSteam] sent connect: protocol=24 version=2026.04.29 secure=0` →
  `Connected to 192.168.1.2:27015` → `My Garry's Mod Server`, `Map: gm_flatgrass`,
  `Server Number: 2`. On the server side the client shows up as `"unnamed"`, SteamID
  `STEAM_ID_LAN`, with `Client connected with invalid ticket` in the server log.
- Signon numbers from that run: `[RetailLua] requesting 65 of 387 server Lua files` →
  `verified and mounted 387 server Lua files (1877902 bytes)`; `[RetailTables] advertising 250
  classes, CRC 546b7a01` → `loaded 250 classes and 311 tables, schema CRC 546b7a01` (one
  warning: `CBaseDoor: 3 props of DT_BaseToggle would land at foreign offsets`); `Client realm
  ready: gamemode 'sandbox' (2409 ms)`. Phases: connected->new 1816 ms, new->prespawn 7924 ms,
  prespawn->spawn 38 ms, spawn->full 4331 ms, full->first frame 2355 ms. In game ~29 fps
  (frame p50 34.5 ms), texture memory 251 MiB.
- A connection to an internet server (`cozy.pizdec.lol:27015`) got `secure=1` in its challenge
  and ended at once with `Disconnected: STEAM validation rejected`: the fake ticket only passes
  an insecure server (`secure=0` in the challenge, as the local listen server); a VAC-secured
  server demands a real Steam ticket.

## Roadmap

### Done

- Rust core with 64 host tests, clippy clean with `-D warnings`.
- Android cross-build for both targets via NDK r27c.
- C ABI with 13 exported functions, verified on device.
- JNI bridge (`src/jni_bridge.rs` -> `com.opengdroid.core.Core`), verified via `app_process`.
- APK built, installed, layout and launch plan shown on screen.
- Engine libraries loaded from the installed GDroid package, entry symbol resolved.
- Font slots filled so menu text is legible.
- Surface pinned to the engine video mode; runtime package shipped, verified and unpacked.
- Main menu renders; `gm_construct` loads and gameplay runs at ~60 fps.
- Frame capture over a broadcast for visual checks.
- Settings screen: launch arguments, resolution, heap size, renderer, plus the engine's startup
  config, persisted and fed into the launch plan.
- Localization screen: reads the game's tables through the core, shows the detected encoding and
  entry count per file, and looks keys up across all of them.
- Addons screen: lists `.gma` archives and unpacked Workshop folders, with the whitelist verdict
  for each archive.

### Not done

- No addon enable/disable: the screen reports what is installed and what the whitelist rejects,
  but does not move or toggle files.
- Steam integration stays an explicit boundary, as in the original.
- No Gradle project: the APK is assembled by `android/build.sh`.
- Engine libraries are redistributed as a release asset rather than built from source; a
  fully self-contained build would compile them.

### Plans

1. Replace `build.sh` with a Gradle project once the app outgrows the manual pipeline.

## License

MIT — see [LICENSE](LICENSE).

---

# Русский

> **Экспериментальная ветка.** Только тесты, не релиз. Стабильное состояние — в ветке `main`.

Открытая реализация лаунчера [GDroid](https://github.com/tinsarfal/GDroid) на Rust —
неофициального Android-порта Source-движка / Garry's Mod.

Цель — чистое ядро на Rust и Android-фронтенд, собираемые в APK, с сохранением совместимости
с раскладкой контента GDroid и его аргументами запуска.

**Текущее состояние: движок работает на реальном устройстве, рисует главное меню Garry's Mod
и играет карту (`gm_construct`, режим sandbox) на ~60 fps.**

## Что работает сейчас

| Область | Состояние |
|---|---|
| Ядро на Rust (`storage`, `launch`, `localize`, `renderer`, `gma`, `engine`) | готово, 64 теста, clippy чистый |
| Android APK (aapt2 + d8 + apksigner, без Gradle) | собирается и ставится |
| Запуск движка на устройстве | меню рисуется, карта грузится, геймплей идёт |
| Захват кадра для визуальной проверки | работает через broadcast и `PixelCopy` |

Проверено на Samsung SM-S711B (Android 14, arm64-v8a, Mali-G76): `gm_construct` грузится за
23,4 с от старта процесса, режим `sandbox` поднимается в обоих realm'ах, вид от первого лица
держит 59,8 fps.

## Зачем это нужно

Анализ оригинальной сборки 0.1.31 выявил конкретные исправимые дефекты, которые проект
устраняет по своей архитектуре:

1. **Локализация сломана.** Все файлы `*_english.txt` — в UTF-16LE, а парсер читает их как
   UTF-8, поэтому все 11 таблиц загружаются с нулём строк. `localize` определяет BOM и
   декодирует правильно, так что переведённые строки действительно появляются.
2. **Рендерер выбирается вручную.** Vulkan включается только если пользователь впишет
   `-sourcevr_native_vulkan` в аргументы запуска. Здесь выбор смоделирован в системе типов
   (`Renderer`) и может определяться автоматически по возможностям устройства.
3. **C-API Steam — заглушка.** `libsteam_api.so` в оригинале — шим на 8,9 КБ; настоящая
   аутентификация живёт в Java-слое. Проект сохраняет эту границу явной, а не делает вид, что
   C-API работает.
4. **Политика хранилища молча блокирует запись.** Пути вроде `cfg/touch.cfg` отвергаются в
   рантайме. `storage` централизует разрешение путей, чтобы такие случаи решались в одном месте.

## Раскладка

```
src/
  lib.rs         корень крейта, версия
  storage.rs     разрешение путей на внешнем хранилище
  launch.rs      аргументы движка + генерация конфига
  launch_plan.rs полный контракт запуска: переменные окружения, argv, проверка готовности
  engine.rs      dlopen входных библиотек, прогрев зависимостей
  fonts.rs       заполнение слотов шрифтов из Roboto самой игры
  renderer.rs    выбор Vulkan/GLES с откатом по маркеру падения
  localize.rs    парсинг локализации с определением кодировки
  gma.rs         разбор архивов аддонов + белый список контента
  jni_bridge.rs  JNI-слой для Android
  ffi.rs         C ABI
  api.rs         общие точки входа для обоих мостов
android/
  build.sh           сборка APK: aapt2 + javac + d8 + zipalign + apksigner
  README.md          окружение сборки, шаг с runtime-ассетами, установка/запуск, захват кадра
  app/
    MainActivity.java  лаунчер: статус-карточка в стиле GDroid, Play, секции строк-инструментов
    GameActivity.java  хостит движок: окружение, шрифты, runtime-пакет, размер поверхности, захват
    Skin.java          примитивы оформления оригинала: палитра, панель, строка, кнопка со срезом
    SettingsActivity.java  аргументы запуска, разрешение, heap, рендерер, стартовый конфиг
    LocalizationActivity.java  читает таблицы игры, показывает определённую кодировку
    AddonsActivity.java  перечисляет архивы .gma и распакованные каталоги Workshop
    EngineLibraries.java  скачивает, проверяет и распаковывает модули движка по требованию
  Core.java          JNI-объявления для libopengdroid.so
  sdl/               исходники Java-слоя SDL (только для компиляции)
  sdl-smali/         тот же слой байткодом, в classes2.dex
.cargo/
  config.toml    кросс-компиляция под Android (NDK clang)
tests/
  device_smoke.c     smoke-тест собранной .so на устройстве
  device_real_file.c разбор реальной UTF-16LE таблицы с устройства
  device_features.c  выбор рендерера + разбор GMA на устройстве
```

## Что было сделано, по шагам

### 1. Ядро на Rust

- `storage` — находит корень контента так же, как GDroid (`/sdcard/srceng`, `Download/srceng`,
  общие папки эмулятора, затем каталог, где реально лежит игра), и предпочитает каталог
  с настоящим `garrysmod/gameinfo.txt` пустой заглушке `srceng`.
- `launch` — строит командную строку движка: `-game`, `-steam`, `-nouserclip`, `-novid`,
  `-hushasserts`, `-mobile`, `-heapsize`, `-fullscreen`, `-w`/`-h`, `+exec android_settings.cfg`,
  затем пользовательские дополнения последними, чтобы они могли переопределять умолчания.
- `localize` — парсит таблицы локализации Source и **обрабатывает BOM UTF-16LE**, который
  оригинальный лаунчер игнорирует.
- `renderer` — выбор Vulkan/GLES как тип, с протоколом маркера падения из оригинала: падение
  Vulkan откатывает на GLES при следующем запуске, вместо бесконечного цикла.
- `gma` — разбор архивов аддонов Garry's Mod плюс белый список, отвергающий библиотеки движка
  и выход за пределы каталога.
- `launch_plan` — полный контракт запуска: пятнадцать переменных окружения, которые ставит
  оригинальный лаунчер (`APP_DATA_PATH`, `VALVE_GAME_PATH`, `APP_LIB_PATH`, `APP_MOD_LIB`,
  `SOURCEVR_GAME`, `SOURCE_GAME`, `SOURCEVR_SHARED_CONTENT_PATH`, `SOURCEVR_WRITE_GAME_PATH`,
  `EXTRAS_VPK_PATH`, `LANG`, `SDL_ANDROID_TRAP_BACK_BUTTON`, `GMOD_FLAT_VULKAN_CACHE`,
  `GMOD_FLAT_TEXTURE_CACHE`, `TMPDIR`, `SQLITE_TMPDIR`), вектор аргументов и проверка
  готовности, которая называет недостающее вместо тихого отказа.

### 2. Кросс-сборка и загрузка нативного кода

- Кросс-сборка под `aarch64-linux-android` и `armv7-linux-androideabi` через NDK r27c.
  `.cargo/config.toml` вызывает `clang.exe` напрямую с явными `--target`/`--sysroot`, потому что
  обёртки `*.cmd` из NDK ломают аргументы линкера на Windows.
- `engine` — входные библиотеки действительно загружаются через `dlopen`, а ошибки bionic
  «первая отсутствующая зависимость» решаются отображением названной зависимости с
  `RTLD_GLOBAL` и повтором.
- `engine::warm_directory` — все `lib*.so` в каталоге движка отображаются заранее, чтобы
  последующий `dlopen("libengine.so")` по soname сам разрешил свои `DT_NEEDED` из уже
  загруженного.

### 3. Android-фронтенд

- APK собирается `android/build.sh` — aapt2, javac, d8, zipalign, apksigner. Без Gradle.
  Java-слой SDL берётся байткодом (`sdl-smali`) из оригинального APK и деxaется в
  `classes2.dex`, потому что используемый d8 из build-tools падает на анонимных классах,
  собранных современным javac.
- `MainActivity` — лаунчер в визуальном языке GDroid: шапка, статус-карточка (READY с зелёной
  полосой, когда план запуска сходится), строка Map, Play / Main menu / LAN и колонка
  инструментов по секциям (Engine libraries, Mod manager, Write android_settings.cfg,
  Localization, Display & controls, Diagnostics, Refresh checks). `Skin` хранит палитру и
  примитивы, из которых оригинал рисует свои экраны — те же цвета, condensed-заголовки,
  hairline-линии, строки с шевронами и кнопка со срезанным углом. Диагностика остаётся в logcat
  и в диалоге Diagnostics.
- `GameActivity` — отдельная activity намеренно: вход в движок передаёт поверхность и главный
  цикл SDL, поэтому сбой там не должен уносить диагностический экран. Она выставляет окружение,
  готовит шрифты, распаковывает runtime-пакет, задаёт размер поверхности и вызывает
  `LauncherMainAndroid`.
- Библиотеки движка **не входят в APK**: они загружаются из установленного пакета GDroid
  (`com.gmodvr.flat`) по абсолютному пути — поэтому объявлены `QUERY_ALL_PACKAGES` и
  `<queries>`.

### 4. Шрифты

Движок ищет `platform/resource/linux_fonts/*.ttf` и `vr_overlay/fonts/*.ttf`. Розничная
установка Garry's Mod их не содержит — десктопная сборка использовала системный стек шрифтов,
поэтому эти файлы никогда не входили в поставку. На Android такого фолбэка нет, и отказ тихий:
нормальный fps, все подписи меню пустые.

`src/fonts.rs` заполняет все 15 слотов (5 имён × 3 каталога) из
`garrysmod/resource/fonts/Roboto-*.ttf`, с откатом на `/system/fonts/Roboto-*.ttf` и
`/system/fonts/DroidSans*.ttf`.

### 5. Чёрный экран: две причины

Движок запускался, грузил все 35 библиотек, рапортовал здоровые 59 fps — а на экране был
чёрный кадр с курсором. Две независимые причины, обе выглядели как работающий движок.

**а) Поверхность не подгонялась под видеорежим.** `liblauncher.so` вызывает Java через JNI:

```java
public static void engineVideoMode(int width, int height)
```

В `GameActivity` этого метода не было. Движок писал `ANDROID_FLAT_PRESENT: engine video mode
1280x720; launcher could not be told`, держал EGL-поверхность на полном размере окна
(2164x864) и рисовал 1280x720 в угол. В композитор попадал только первый кадр — экран на нём
и застывал.

Исправление реализует колбэк и повторяет логику `WindowBuffer.fixedSize` из оригинала: если
видеорежим движка меньше экрана, буфер SurfaceView фиксируется на режиме, а масштабирует
композитор. Буфер также фиксируется в `onCreate`, до старта потока SDL, потому что колбэк
приходит только когда движок уже работает — к тому моменту EGL-поверхность создана неверного
размера.

Результат: `SDL window 2280x1080, EGL surface 1280x720; presenting to the surface size`.

**б) Отсутствовал runtime-пакет.** Движок монтирует `EXTRAS_VPK_PATH` как дополнительный
GAME-путь поиска и берёт из `<path>/lua` один из Lua-корней. Лаунчер указывал на
`files/runtime.zip`, которого не существовало. Lua-realm меню поднимался с **тремя** корнями
вместо четырёх:

```
[GLua] 3 Lua roots:                         [GLua] 4 Lua roots:
  .../garrysmod/addons/.../lua/               .../garrysmod/addons/.../lua/
  .../garrysmod/lua/                          .../garrysmod/lua/
  .../garrysmod/gamemodes/                    .../garrysmod/gamemodes/
                                              .../files/runtime/lua/     <- не хватало
[GModMenu] Menu realm initialized successfully.   (то же самое - отказ тихий)
```

Меню инициализировалось, сообщало об успехе и не рисовало ничего.

Исправление: `assets/runtime.zip` (18 МБ: `lua/`, `materials/`, `shaders/`, `platform/`,
`vr_overlay/`) вместе с `assets/runtime.sha256` кладётся в APK, архив проверяется по этому
хешу и распаковывается в `filesDir/runtime`, который передаётся движку как `EXTRAS_VPK_PATH`.
Упаковку делает `aapt2 link -A assets`.

### 6. Запуск карты и захват кадров

- `GameActivity` раньше передавала пустую строку extras, поэтому движок мог дойти только до
  главного меню. Теперь аргументы берутся из intent-extra `extras` с откатом на настройку
  `launch_args`. `MainActivity` пробрасывает свой extra, а булев `autostart` избавляет от
  нажатия кнопки:

  ```bash
  adb shell am start -n com.opengdroid.app/.MainActivity \
      --ez autostart true --es extras "+map gm_construct"
  ```

  `GameActivity` не экспортирована — напрямую её не запустить, и это блокирование как раз
  удерживает поверхность движка от других приложений.

- `adb screencap` отдаёт чёрный кадр для окна движка: буфер уходит на DEVICE-плоскость
  композитора, которую захват со стороны композитора не читает. `GameActivity` вместо этого
  отвечает на broadcast `com.opengdroid.app.CAPTURE` и читает буфер поверхности напрямую через
  `PixelCopy`, записывая один кадр в `Android/data/com.opengdroid.app/files/engine-frame.png`.
  Именно два одинаковых `md5sum` доказали, что экран действительно застыл, а не что это
  артефакт захвата.

### 7. Настройки

Лаунчер держал 1280x720, heap 1024 МБ и OpenGL ES зашитыми, а `android_settings.cfg` писал тремя
строками прямо в Java. Теперь и то и другое — настройки, которыми владеет пользователь.

`SettingsActivity` сохраняет ширину, высоту, heap, рендерер, пользовательские аргументы,
`fps_max`, прозрачность тача, джойстик, спринт-переключатель и масштаб UI в настройках
`settings`. `GameActivity` читает их при сборке командной строки, поэтому разрешение и рендерер
при запуске — те же, что на экране; это видно в строке лога
`режим 1280x720, heap 1024 МБ, рендерер OpenGL ES`.

Тело конфига **не** собирается в Java. `Core.configLines` отдаёт `launch::config` из
Rust-ядра через JNI — тот самый генератор, который покрыт хостовыми тестами. Дублировать формат
в Java — это и есть способ развести файл на диске и экран: прежний писатель давал три ключа,
ядро даёт шесть.

### 8. Локализация

Тот самый дефект, ради которого проект существует, оставался недоступным из приложения: ядро
обрабатывало BOM UTF-16LE, хостовые тесты это покрывали, но ни один экран не читал таблицы —
значит на реальном контенте фикс ничем не подтверждался.

`Core.localizationReport` отдаёт разобранную таблицу через JNI как
`{"ok":bool,"encoding":string,"count":usize,"entries":[[key,value],...]}`. Записи — пары, а не
объект: таблицы Source на практике повторяют ключи, и форма-объект молча потеряла бы дубликаты.
Таблица передаётся **сырыми байтами** — кодировку определяет ядро, и декодирование в Java
свело бы смысл вызова к нулю.

`LocalizationActivity` читает таблицы, показывает определённую кодировку и число записей по
каждому файлу и ищет ключ по всем сразу.

Два факта о данных выяснились только на реальном контенте, и оба сначала были угаданы неверно:

- Ключи хранятся **без** ведущего `#`, который движок передаёт при подстановке токена
  (`"HL2_Chapter1_Title"` ищется как `#HL2_Chapter1_Title`), поэтому поиск его срезает.
- Не каждый токен, на который ссылается движок, есть в этих таблицах: `#Valve_Hud_SUIT` светится
  в логе движка, но отсутствует во всех пяти файлах — поэтому ключ по умолчанию взят тот,
  который реально присутствует.

Проверено на SM-S711B: пять таблиц, 351 запись и
`HL2_Chapter1_Title -> POINT INSERTION (hl2_english.txt)`.

### 9. Аддоны

Разбор `gma` был в ядре и доступен через JNI, но приложение им не пользовалось — отвергнутый
архив проявился бы только как контент, который молча не смонтировался.

`AddonsActivity` обрабатывает обе формы, которые реально встречаются в установке, потому что на
этом устройстве есть обе:

- **архив `.gma`**, разбираемый `Core.gmaInfo` — название, автор, версии и сколько путей архива
  белый список принимает или отвергает;
- **распакованный каталог Workshop** с `workshop.json` — то, что даёт загрузка из Мастерской.
  Ядру здесь разбирать нечего, поэтому экран читает этот файл напрямую.

Показывается только сводка: названия, размеры и вердикт белого списка. Экран отвечает на вопрос
«что установлено и не отвергнуто ли что-то», а не «полистать содержимое».

Проверено на SM-S711B сразу на обеих ветках: установленный каталог Workshop плюс пробный архив,
собранный с двумя путями, которые обязаны быть отвергнуты (`lua/bin/gmod_probe_linux.dll` и
`../../escape.txt`). Экран сообщил `архивов 1, каталогов 1, отвергнуто путей 2` — ровно те два
заложенных пути.

### 10. Работа без рута: загрузка библиотек движка

Модули движка не входят в этот APK. Они загружались из установленного пакета GDroid по
абсолютному пути, а это работает только пока платформа позволяет процессу отображать файлы из
чужого `nativeLibraryDir` — на устройстве без рута загрузчик отказывает, и запуск умирал внутри
`dlopen` с сообщением, которое ничего не называет. На практике приложение вообще не могло
работать на нерутованном телефоне.

Теперь библиотеки публикуются как ассеты релиза и лежат в собственном `filesDir` приложения:
`engine-libs-0.1.31-arm64` (34 файла, 69,1 МиБ распакованных, 30,2 МиБ архив) и
`engine-libs-0.1.30-armv7` (35 файлов, 60,3 МиБ распакованных — те же модули плюс заглушка
`libaaudio.so` из патча под API 25). `dlopen` файла внутри домашнего каталога приложения разрешён
на всех поддерживаемых уровнях API; с Android 10 ограничен только `execve`, а его загрузчик не
вызывает.

`EngineLibraries` реализует весь путь:

- качает по HTTPS, вручную проходя редирект GitHub на CDN (URL отдаёт 302 на подписанный хост,
  поэтому редиректы обрабатываются сами, а не отдаются платформе);
- сверяет архив с SHA-256, опубликованным в описании релиза — подменённый архив отвергается до
  распаковки;
- распаковывает в соседний каталог `.pending` и переименовывает на место, чтобы прерванный
  запуск не оставил недособранный набор, который проверка по размеру приняла бы за полный;
- сверяет каждый файл по имени и размеру с манифестом — это же и есть критерий «полный» при
  каждом следующем старте: хешировать 72 МБ на каждый запуск дороже, чем экономит запуск;
- ставит бит выполнения на каждый файл, без него `dlopen` падает с `EACCES`;
- отказывается качать, когда набора под этот процесс нет: архивы по-ABI, и выбор идёт по
  `Process.is64Bit()`, а не по `SUPPORTED_ABIS` — arm64-телефон, запустивший приложение
  32-битным процессом, всё равно перечисляет `arm64-v8a`, и неверный набор был бы принят
  только затем, чтобы загрузчик отверг его с «is 64-bit instead of 32-bit».

Порядок выбора: скачанный набор → каталог GDroid, причём проверенный через `dlopen`, а не
предположенный существующим (каталог может прекрасно листаться и всё равно быть отвергнутым).
Этот порядок обязан быть одним и тем же во всём процессе: в обоих каталогах файлы с одинаковыми
soname, и как только одна копия отображена, загрузчик разрешает вторую по ней — проверка каталога
GDroid после загрузки скачанного набора сообщила об отсутствии символа, который в файле явно
есть. `GameActivity` качает до того, как SDL забирает поверхность, поэтому отказ сообщается с
причиной, а не после потери окна. `MainActivity` показывает, сколько файлов набора на месте и
принимает ли их загрузчик, даёт кнопку для скачивания и называет выбранный источник.

Проверено на SM-S711B, где скачанный набор был единственным источником: 34/34 файла на arm64,
35/35 на armv7, набор переживает обновление APK, движок пишет пути `LoadLibrary` под
`files/engine-lib`, `gm_construct` грузится за 15,6 с (arm64) и 19,6 с (armv7), и карта идёт.

На armv7 загрузчик ещё и научил важному: значения `RTLD_*` в bionic на LP32 не те же, что на
LP64 (`RTLD_NOW=0x00000`, `RTLD_GLOBAL=0x00002`), поэтому LP64-пара падает с
«invalid flags to dlopen: 0x102». `engine.rs` теперь выбирает константы по разрядности цели.

## Проверено на устройстве

Samsung SM-S711B, Android 14 (API 34), arm64-v8a, Mali-G76, GL ES 3.2.

```
Vulkan: 1.1+ (4198400)          рендерер: {"vulkan":false,"notice":null}
загружено 34 библиотеки движка  LauncherMainAndroid найден
шрифты: готово, 15/15           runtime распакован, 286 файлов
SDL window 2280x1080, EGL surface 1280x720
[GLua] 4 Lua roots (включая files/runtime/lua)
[GModMenu] Menu realm initialized successfully     -> главное меню рисуется
gm_construct.bsp, режим sandbox
[loadtime] LOAD TOTAL (map->first frame) 23396 ms
FLAT_FRAMES: 59.8 fps, кадр p50 17.0 мс, работа p50 8.5 мс
```

Та же сборка как armeabi-v7a (`ABI=armeabi-v7a`), проверена в 32-битном процессе на том же
устройстве: загружено 35 библиотек (34 + заглушка `libaaudio.so`), `gm_construct` грузится за
19,6 с, на кадре карта с HUD и гравипушкой.

## C ABI

Библиотека собирается как `cdylib` с небольшим C-интерфейсом, чтобы Android-фронтенд мог
вызывать её через JNI или напрямую из C:

| Функция | Назначение |
|---|---|
| `opengdroid_version()` | Статическая строка версии (не освобождать) |
| `opengdroid_shared_root(external_root)` | Найденный корень контента, освобождает вызывающий |
| `opengdroid_build_args(game_dir, w, h, fullscreen, heap_mb, renderer, extras)` | Командная строка движка, освобождает вызывающий |
| `opengdroid_localization_count(bytes, len)` | Число записей, `-1` при ошибке декодирования |
| `opengdroid_localization_lookup(bytes, len, key)` | Значение по ключу, освобождает вызывающий, null если нет |
| `opengdroid_renderer_launch(files_dir, requested, device_version)` | JSON `{"vulkan":bool,"notice":...}`, освобождает вызывающий |
| `opengdroid_renderer_clear(files_dir)` | Сбрасывает маркер отката: `0` ok, `-1` плохой аргумент, `-2` I/O |
| `opengdroid_gma_count(bytes, len)` | Файлов в `.gma`, `-1` если это не простой архив |
| `opengdroid_gma_info(bytes, len)` | JSON-метаданные, включая счётчики принятых и отвергнутых |
| `opengdroid_gma_path_allowed(path)` | `1` разрешён, `0` отвергнут, `-1` плохой аргумент |
| `opengdroid_string_free(ptr)` | Освобождает любую строку выше |

Все строки пересекают границу как UTF-8 с завершающим NUL. `renderer` равен `1` для Vulkan,
любое другое значение — OpenGL ES.

## Сборка

Требуется: Rust stable с Android-таргетами, NDK r27c, JDK 21, build-tools, `android.jar`
и jar для smali.

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi
cargo test                      # тесты на хосте
cargo build --release --target aarch64-linux-android
```

APK нужен runtime-пакет движка, который не хранится в этом репозитории:

```bash
mkdir -p android/assets
unzip -j -o "GDroid-0.1.31.apk" "assets/runtime.zip" "assets/runtime.sha256" -d android/assets
sha256sum android/assets/runtime.zip   # должен совпасть с содержимым runtime.sha256
```

Затем:

```bash
export JAVA_HOME=...            # JDK 21
export ANDROID_JAR=.../android.jar
export BUILD_TOOLS=.../build-tools/android-13
export NDK_BIN=.../ndk/toolchains/llvm/prebuilt/<host>/bin
export SMALI_JAR=.../smali.jar
cd android && bash build.sh     # -> android/build/app-signed.apk
```

Подробности, включая особенность дисплея 2 на DeX, — в [android/README.md](android/README.md).

## Тесты

```bash
cargo test
```

64 теста на хосте покрывают определение BOM, декодирование UTF-16LE (включая случай, на
котором падает оригинальный лаунчер), сборку аргументов, определение токена рендерера, разбор
extras, ограничение heap, сборку окружения и разрешение путей.

## Заметки о совместимости

Раскладка контента совпадает с GDroid, поэтому существующая установка продолжает работать:

- Корень контента: первый существующий из `/sdcard/srceng`, `Download/srceng`, общих папок
  эмулятора.
- Контент игры часто симлинк: `<app files>/custom-content-garrysmod` ->
  `/sdcard/Download/Garry's Mod`.
- Аргументы запуска читаются из настройки `launch_args` и передаются дословно, поэтому `+map`,
  `+connect` и `-sourcevr_native_vulkan` работают как раньше.

## Сеть: подключение к серверу Garry's Mod на ПК

Проверено на ПК-установке Garry's Mod 2026.12.11 (x86-64, exe build 10261, Network version
2026.04.29, протокол 24) и её listen-сервере (`gmod.exe`, карта `gm_flatgrass`, UDP 27016,
192.168.1.2 в локальной сети). Телефон: Samsung SM-S711B (Android 14, arm64-v8a).

Что делает движок GDroid 0.1.31 (`libengine.so`, arm64), по дизассемблированию:

- Встроенный протокол — **27**: команда `version` печатает 27, поле `m_nProtocol`
  (`[x19,#0x168]`) выставляется в 27 в конструкторе состояния клиента и в `Connect()`.
- В обработчике challenge клиент читает `authprotocol` сервера. При `PROTOCOL_STEAM` (3) он
  переключает `m_nProtocol` на **24** (розничный протокол ПК) и пишет в лог
  `[RetailSteam] sent connect: protocol=24 version=... secure=...`. При авторизации по hashed
  CD key протокол остаётся 27.
- В retail-ветке есть проверка схемы классов: `[RetailTables] advertising %d classes,
  CRC %08x` / `[RetailTables] loaded %d classes and %d tables, schema CRC %08x`. Сборка ждёт
  250 классов и иначе предупреждает: `Retail server class schema is incompatible: server has
  %d classes; this build supports %d. Update the retail schema for this server version.`
  Также монтируются Lua-файлы сервера: `[RetailLua] verified and mounted %u server Lua files
  (%u bytes) before realm startup`.
- Серверная сторона (`CBaseServer::CheckProtocol`) принимает только протокол 27 и отвергает
  остальные сообщением о несовпадении версий — сервер, поднятый на GDroid, не пустит
  ПК-клиента с протоколом 24.
- Дерево `engine/_port/se` — это nillerusr source-engine с `PROTOCOL_VERSION 25` и без
  retail/GModNet-кода: это не движок Android-версии Garry's Mod, и его сборка не повторяет
  поведение GDroid.

Что получилось на устройстве:

1. Брандмауэр Windows (входящие по умолчанию блокируются) резал UDP с телефона на 27016:
   клиент писал только `Connection failed after 4 retries`. Добавление правила на входящий
   UDP 27015/27016/27005/27020 открыло путь.
2. Запуск этого лаунчера командой
   `adb shell am start -n com.opengdroid.app/.MainActivity --ez autostart true --es extras '+connect 192.168.1.2:27016'`
   доходит до `Connecting to 192.168.1.2:27016...`, уходит в retail-ветку протокола 24, затем
   пишет `Steam authentication bridge unavailable` и отключается. Движок зовёт Java-класс
   `com.sourcevrport.platform.GModSteamAuth`; он есть в APK GDroid (вместе с JavaSteam), но
   отсутствует в этом лаунчере — шаг получения Steam-тикета здесь не выполняется.
3. В самом GDroid 0.1.31 «LAN MULTIPLAYER -> JOIN BY IP» добавляет `+connect` только если в
   сохранённых `launch_args` нет `+map`/`+load`/`+connect` (`LaunchArguments.build`). При
   сохранённых `-sourcevr_native_vulkan +map gm_construct` кнопка JOIN запускала локальную игру
   на `gm_construct`. Если прописать в аргументах запуска
   `-sourcevr_native_vulkan +connect 192.168.1.2:27016` и нажать PLAY, в командной строке
   появляется `+connect 192.168.1.2:27016`, и движок пишет
   `Disconnected: Sign in to Steam in the launcher and remember the session to join Steam
   servers.` (`Host_Disconnect ... reason='Steam authentication failed'`).
4. Это сообщение выдаёт `GModSteamSession.logOn`: сохранённой Steam-сессии нет
   (`SteamIdentityProvider.savedIdentity()` возвращает null), тикет не выдаётся. Чтобы зайти на
   такой сервер, нужно войти в Steam в лаунчере GDroid («Download from Steam») и сохранить
   сессию.

### Пакетная проверка рукопожатия

Сырой UDP-пробник по тому же listen-серверу (192.168.1.2, UDP 27015) воспроизвёл обмен
`C2S_CONNECT` целиком и показал, что именно принимает розничный сервер:

- Константа протокола: `CBaseServer::CheckProtocol` в `bin/win64/engine.dll` — `cmp r8d, 0x18`
  (24). При протоколе больше 24 ответ `#GameUI_ServerRejectOldProtocol`, меньше 24 —
  `#GameUI_ServerRejectNewProtocol`. 24 проходит, 25/26/27 отвергаются. Значит, retail-ветка
  GDroid (24) совпадает с ПК-сервером, а встроенный 27 — нет.
- Challenge: `A2S_GETCHALLENGE` (`'q'`) плюс long clientChallenge возвращает `'A'`, magic
  `0x5a4f4933` (смещение 5), challengeNr (9), clientChallenge (13), authProtocol (17) — все поля
  little-endian. Если брать значение из ответа `A2S_PLAYER` (`'U'`), сервер отвечает
  `#GameUI_ServerRejectBadChallenge`.
- Тело `C2S_CONNECT` (`'k'`) по порядку: long protocol (24), long authProtocol (3), long
  challengeNr, long clientChallenge, long token `0xA2B0CDE7`, string name, string password,
  string productVersion, затем — только для authProtocol 3 — `short` длина ключа (≤ 0x800) и
  столько же байт ключа. Проверено снятием каждого элемента: без токена —
  `#GameUI_ServerRejectOldVersion`, ключ без префикса длины —
  `#GameUI_ServerRejectBadSteamKey`, неверный протокол — `#GameUI_ServerRejectOldProtocol`.
- productVersion должен совпадать с `PatchVersion` из `steam.inf` (`2026.04.29`): меньшая строка
  отвергается как `#GameUI_ServerRejectOldVersion`, большая — `#GameUI_ServerRejectNewVersion`.
- Строка `#GameUI_ServerRejectOldVersion` (адрес `0x1803cf7d0`, ссылки `0x18016f2d9` и
  `0x18016f3cd`) используется для двух разных отказов: несовпадение CRC32 challenge и более
  старый productVersion. По ней в логе клиента нельзя заключить, что «протокол слишком новый».
- С протоколом 24, правильным challenge, токеном, версией и 32-байтовым ключом listen-сервер
  ответил `#GameUI_ServerRejectServerFull`: все проверки до поиска свободного слота клиента
  прошли, включая длину ключа. Поиск слота идёт раньше проверки Steam-авторизации, поэтому о
  приёме тикета эта проба ничего не говорит.
- Откуда берётся `authprotocol`: vtable `CBaseServer` начинается с `0x1803ca478` (непосредственно
  перед ней лежит указатель RTTI), `ReplyChallenge` — слот `0x1e0` (`0x18016fac0`), и она
  вызывает слот `0x1a8` = `GetChallengeNr` (`0x18016d040`, CRC32 от `(ip << 32) +
  m_CurrentRandomNonce`, nonce по `[this + 0x16c]`) и слот `0x1b0` = `GetChallengeType`
  (`0x18016d0a0`). Последняя возвращает 3 (`PROTOCOL_STEAM`), если истинно `0x1801c2370()`,
  либо непуст Steam-контекст из `SteamInternal_ContextInit`, либо истинно `vtable[0xb0]`;
  иначе 2 (`PROTOCOL_HASHEDCDKEY`). Listen-сервер идёт по ветке `3`.
- `sv_lan` в retail — тупик: строка лежит по `0x180399bec`, но ни абсолютных qword-ссылок, ни
  RIP-relative ссылок на неё в `engine.dll` нет вообще. `AllowDebugDedicatedServerOutsideSteam()`
  — compile-time (`#define` в SDK-дереве), так что никакой серверный флаг не переключит
  `authprotocol` на 2: ПК-сервер Garry's Mod всегда отвечает 3.
- После корректного `C2S_CONNECT` с мусорным 32-байтовым ключом сервер отвечает
  `S2C_CONNECTION` (`'B'` + эхо clientChallenge + `0000000000\0`), а затем 20 с повторяет
  20-байтовый connectionless-пакет `'B'` примерно раз в секунду и шлёт netchannel-пакеты
  (17 байт, 4-байтовый sequence 1, 2, 3 …, внутри challenge и `0x00ecd420`) — и не кикает.
  Значит, на этапе connect тикет не проверяется, слот остаётся занятым и ждёт клиента.
- 32-байтовый «ключ» разбирается уже на connect: полностью нулевой ключ отвергается с
  `Bad SteamID` (формат отказа: `\xff\xff\xff\xff` `'9'` + эхо clientChallenge + сообщение),
  а 32 случайных ненулевых байта проходят до `S2C_CONNECTION`. Имя и clientChallenge на
  результат не влияют — только байты ключа. Значит, внутри ключа нужен структурно валидный
  SteamID, то есть настоящий Steam-тикет.

### Подменённый SteamID-тикет (пропатченный APK)

Шаг с тикетом можно закрыть без входа в Steam, пропатчив сам APK GDroid:

- apktool-разборка `GDroid-0.1.31.apk`; в `com.sourcevrport.platform.GModSteamAuth` метод
  `ticket()[B` заменён на жёстко заданный 40-байтовый массив (`00 4c 5e 02 01 00 10 01 …`,
  первые восемь байт — SteamID64 в little-endian, остальное произвольно) вместо вызова
  JavaSteam. APK пересобран, подписан самодельным ключом и установлен на телефон.
- С этим APK телефон зашёл на ПК-сервер (UDP 27015) и играл около шести минут:
  `[RetailSteam] sent connect: protocol=24 version=2026.04.29 secure=0` →
  `Connected to 192.168.1.2:27015` → `My Garry's Mod Server`, `Map: gm_flatgrass`,
  `Server Number: 2`. На сервере клиент виден как `"unnamed"`, SteamID `STEAM_ID_LAN`, в логе
  сервера — `Client connected with invalid ticket`.
- Цифры signon из того запуска: `[RetailLua] requesting 65 of 387 server Lua files` →
  `verified and mounted 387 server Lua files (1877902 bytes)`; `[RetailTables] advertising 250
  classes, CRC 546b7a01` → `loaded 250 classes and 311 tables, schema CRC 546b7a01` (одно
  предупреждение: `CBaseDoor: 3 props of DT_BaseToggle would land at foreign offsets`);
  `Client realm ready: gamemode 'sandbox' (2409 ms)`. Фазы: connected->new 1816 мс,
  new->prespawn 7924 мс, prespawn->spawn 38 мс, spawn->full 4331 мс, full->first frame 2355 мс.
  В игре ~29 fps (кадр p50 34.5 мс), текстурной памяти 251 МиБ.
- Подключение к интернет-серверу (`cozy.pizdec.lol:27015`) получило `secure=1` в challenge и
  сразу закончилось `Disconnected: STEAM validation rejected`: подменённый тикет проходит только
  на небезопасном сервере (`secure=0` в challenge, как у локального listen-сервера);
  VAC-защищённый сервер требует настоящий Steam-тикет.

## План

### Готово

- Ядро на Rust, 64 теста, clippy чистый с `-D warnings`.
- Кросс-сборка под оба таргета через NDK r27c.
- C ABI с 13 экспортируемыми функциями, проверено на устройстве.
- JNI-мост (`src/jni_bridge.rs` -> `com.opengdroid.core.Core`), проверено через `app_process`.
- APK собран, установлен, раскладка и план запуска видны на экране.
- Библиотеки движка загружаются из установленного пакета GDroid, входной символ найден.
- Слоты шрифтов заполнены, текст меню читается.
- Поверхность зафиксирована под видеорежим; runtime-пакет вложен в APK, проверяется и
  распаковывается.
- Главное меню рисуется; `gm_construct` грузится, геймплей идёт на ~60 fps.
- Захват кадра по broadcast для визуальных проверок.
- Экран настроек: аргументы запуска, разрешение, heap, рендерер и стартовый конфиг движка —
  сохраняются и попадают в план запуска.
- Экран локализации: читает таблицы игры через ядро, показывает определённую кодировку и число
  записей по файлам, ищет ключи по всем сразу.
- Экран аддонов: перечисляет архивы `.gma` и распакованные каталоги Workshop, с вердиктом белого
  списка по каждому архиву.

### Не сделано

- Нет включения/отключения аддонов: экран показывает, что установлено и что отвергнуто белым
  списком, но не перемещает и не переключает файлы.
- Библиотеки движка распространяются ассетом релиза, а не собираются из исходников; полностью
  автономная сборка компилировала бы их сама.
- Интеграция со Steam остаётся явной границей, как и в оригинале.
- Нет проекта Gradle: APK собирается `android/build.sh`.

### Планы

1. Заменить `build.sh` проектом Gradle, когда приложение перерастёт ручной пайплайн.

## Лицензия

MIT — см. [LICENSE](LICENSE).
