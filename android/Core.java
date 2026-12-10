package com.opengdroid.core;

/**
 * Kotlin/Java side of the native bridge.
 *
 * <p>Every method maps to a {@code Java_com_opengdroid_core_Core_*} symbol exported by
 * {@code libopengdroid.so}. Strings are UTF-8 on the Rust side; byte arrays are used for file
 * payloads so no encoding round-trip happens in Java.
 */
public final class Core {
    static {
        System.loadLibrary("opengdroid");
    }

    private Core() {}

    /** Crate version, for diagnostics. */
    public static native String version();

    /** Resolves the game-content root beneath external storage. */
    public static native String sharedRoot(String externalRoot);

    /**
     * Builds the engine command line.
     *
     * @param rendererId 1 for Vulkan, anything else for OpenGL ES
     */
    public static native String buildArgs(
            String gameDir,
            int width,
            int height,
            boolean fullscreen,
            int heapMb,
            int rendererId,
            String extras);

    /** Number of entries in a localization table, or -1 if it cannot be decoded. */
    public static native long localizationCount(byte[] payload);

    /** Value for a localization key, or null when absent or undecodable. */
    public static native String localizationLookup(byte[] payload, String key);

    /**
     * Reports a whole localization table: detected encoding and every entry.
     *
     * <p>Returns {@code {"ok":bool,"encoding":string,"count":usize,"entries":[[key,value],...]}}.
     * Takes raw bytes, not text — the encoding is what this call determines.
     */
    public static native String localizationReport(byte[] payload);

    /**
     * Renderer decision for this launch as JSON: {@code {"vulkan":bool,"notice":string|null}}.
     *
     * @param deviceVersion value of {@code android.hardware.vulkan.version}; 4198400 is Vulkan 1.1
     */
    public static native String rendererLaunch(String filesDir, boolean requested, int deviceVersion);

    /** Clears the renderer fallback marker: 0 ok, -1 bad argument, -2 I/O error. */
    public static native int rendererClear(String filesDir);

    /** Number of files in a .gma archive, or -1 when the payload is not a plain archive. */
    public static native long gmaCount(byte[] payload);

    /** Archive metadata as JSON, or null when the payload cannot be parsed. */
    public static native String gmaInfo(byte[] payload);

    /** 1 when the addon path is allowed, 0 when rejected, -1 on a bad argument. */
    public static native int gmaPathAllowed(String path);

    /**
     * Full launch plan as JSON: command line, environment and readiness.
     *
     * <p>Shape: {@code {"ready":bool,"game_installed":bool,"blockers":[string],
     * "missing_entry_libraries":[string],"missing_engine_libraries":[string],
     * "command":string,"args":[string],"env":[string]}}.
     *
     * @param rendererId 1 for Vulkan, anything else for OpenGL ES
     */
    public static native String launchPlan(
            String sharedRoot,
            String gameId,
            String nativeLibDir,
            String userDir,
            String engineContent,
            String runtimeVpk,
            String cacheDir,
            int width,
            int height,
            boolean fullscreen,
            int heapMb,
            int rendererId,
            String extras);

    /**
     * Loads the engine entry libraries with {@code dlopen} and reports the outcome.
     *
     * <p>Shape: {@code {"all_loaded":bool,"entry_symbol":bool,"failed":[string],
     * "errors":[string],"libraries":[{"name":string,"loaded":bool,
     * "error":string|null,"entry_symbol":bool}]}}.
     *
     * <p>Libraries are unloaded again, so the call has no lasting effect.
     */
    public static native String engineProbe(String libraryDir);

    /**
     * Builds the engine argument vector, one argument per line.
     *
     * <p>Newline-separated because content paths contain spaces.
     */
    public static native String launchArgsLines(
            String sharedRoot,
            int width,
            int height,
            boolean fullscreen,
            int heapMb,
            int rendererId,
            String extras);

    /** Builds the engine environment, one {@code KEY=VALUE} pair per line. */
    public static native String launchEnv(
            String sharedRoot,
            String gameId,
            String nativeLibDir,
            String userDir,
            String engineContent,
            String runtimeVpk,
            String cacheDir);

    /** Loads the entry libraries and keeps them mapped for the engine. */
    public static native String loadEngineLibraries(String libraryDir);

    /**
     * Renders the {@code android_settings.cfg} body the engine executes at startup.
     *
     * <p>Same generator the Rust core owns, so the settings screen and the file on disk cannot
     * drift apart.
     */
    public static native String configLines(
            int fpsMax,
            int touchOpacityPercent,
            boolean showJoystick,
            boolean sprintToggle,
            int uiScalePercent);

    /**
     * Fills the engine's font slots under the game directory.
     *
     * <p>The engine reads {@code platform/resource/linux_fonts/*.ttf} for the flat UI and
     * {@code vr_overlay/fonts/*.ttf} for the VR overlay; a retail Garry's Mod install ships
     * neither, so every menu label renders blank without this.
     *
     * <p>Shape: {@code {"ready":bool,"total":int,"created":[string],"present":[string],
     * "missing":[string],"failed":[string]}}.
     */
    public static native String ensureFonts(String gameDir);
}
