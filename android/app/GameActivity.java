package com.opengdroid.app;

import android.os.Bundle;
import android.util.Log;

import com.opengdroid.core.Core;

import org.libsdl.app.SDLActivity;

import java.io.File;

/**
 * Hosts the Source engine.
 *
 * <p>This is a separate activity on purpose: entering the engine hands the surface and the main
 * loop to SDL, so a failure here must not take the diagnostic screen with it.
 *
 * <p>The engine libraries are not bundled with this app. They are loaded from the installed GDroid
 * package by absolute path — see {@link #engineLibraryDir()}.
 */
public final class GameActivity extends SDLActivity {
    private static final String TAG = "OpenGDroid";

    /** Argument vector handed to {@code LauncherMainAndroid}. */
    private String[] arguments = new String[0];

    @Override
    public void onCreate(Bundle savedInstanceState) {
        String sharedRoot = Core.sharedRoot(
                android.os.Environment.getExternalStorageDirectory().getAbsolutePath());

        // The engine reads its paths from the environment, so this must happen before the SDL
        // thread starts on resume.
        applyEnvironment(sharedRoot);
        provisionFonts(sharedRoot);
        arguments = buildArguments(sharedRoot);

        Log.i(TAG, "GameActivity: " + arguments.length + " аргументов движка");
        super.onCreate(savedInstanceState);
    }

    /**
     * Sets every variable the engine reads.
     *
     * <p>The list comes from the original launcher; a missing one makes the engine write to an
     * unwritable path and fail far from the cause.
     */
    private void applyEnvironment(String sharedRoot) {
        String nativeLibDir = getApplicationInfo().nativeLibraryDir;
        String engineLibDir = engineLibraryDir();
        String candidates = engineLibDir == null ? nativeLibDir : nativeLibDir + ":" + engineLibDir;

        String env = Core.launchEnv(sharedRoot, "garrysmod", candidates,
                new File(getFilesDir(), "user/garrysmod").getAbsolutePath(),
                // The shared content root is the install root itself, which holds
                // platform/ and garrysmod/. Pointing at <root>/common (a directory
                // that does not exist) leaves the engine unable to read
                // scripts/surfaceproperties_manifest.txt and it aborts in SV_InitGameDLL.
                sharedRoot,
                new File(getFilesDir(), "runtime.zip").getAbsolutePath(),
                getCacheDir().getAbsolutePath());

        if (env == null) {
            Log.e(TAG, "GameActivity: окружение не построено");
            return;
        }
        for (String line : env.split("\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq);
            String value = line.substring(eq + 1);
            try {
                android.system.Os.setenv(key, value, true);
            } catch (Exception e) {
                Log.e(TAG, "GameActivity: не удалось выставить " + key + ": " + e.getMessage());
            }
        }
        Log.i(TAG, "GameActivity: окружение выставлено");
    }

    /**
     * Fills the engine's font slots before the engine starts.
     *
     * <p>The engine looks for {@code platform/resource/linux_fonts/*.ttf} and
     * {@code vr_overlay/fonts/*.ttf}. A retail Garry's Mod install ships neither, and without
     * them every menu label renders blank while the engine still reports a healthy frame rate —
     * a silent failure that looks like a rendering bug.
     *
     * <p>Failures are logged, not thrown: missing fonts cost legibility, not the launch.
     */
    private void provisionFonts(String sharedRoot) {
        String gameDir = new File(sharedRoot, "garrysmod").getAbsolutePath();
        try {
            String json = Core.ensureFonts(gameDir);
            Log.i(TAG, "GameActivity: шрифты: " + json);
        } catch (Throwable e) {
            Log.e(TAG, "GameActivity: подготовка шрифтов не удалась: " + e);
        }
    }

    /** Builds the argument vector the engine receives. */
    private String[] buildArguments(String sharedRoot) {
        int width = 1280;
        int height = 720;
        String args = Core.launchArgsLines(sharedRoot, width, height, true, 1024, 0, "");
        if (args == null || args.isEmpty()) {
            return new String[0];
        }
        return args.split("\n");
    }

    /** Loads the entry libraries from the engine directory instead of this APK. */
    @Override
    public void loadLibraries() {
        String dir = engineLibraryDir();
        if (dir == null) {
            throw new UnsatisfiedLinkError("GDroid не установлен: библиотеки движка недоступны");
        }

        // Step 1: map the dependencies (libtogl, libsteam_api, ...) globally. Bionic will not
        // resolve a sibling DT_NEEDED, so this has to happen before the entry libraries.
        String json = Core.loadEngineLibraries(dir);
        Log.i(TAG, "GameActivity: загрузка библиотек: " + json);
        if (json == null || !json.contains("\"all_loaded\":true")) {
            throw new UnsatisfiedLinkError("не загрузились библиотеки движка: " + json);
        }

        // Step 2: register the entry libraries with this class loader. A bare dlopen maps them
        // but leaves them invisible to JNI, and nativeSetupJNI then fails to resolve.
        for (String name : getLibraries()) {
            System.load(dir + "/lib" + name + ".so");
        }
    }

    /** SDL loads these two before the entry point runs. */
    @Override
    public String[] getLibraries() {
        return new String[] {"SDL2", "launcher"};
    }

    /** Entry symbol exported by {@code liblauncher.so}. */
    @Override
    public String getMainFunction() {
        return "LauncherMainAndroid";
    }

    /**
     * Absolute path of {@code liblauncher.so}.
     *
     * <p>SDL opens this path itself, and the default would point at this APK's own library
     * directory, where the file does not exist.
     */
    @Override
    public String getMainSharedObject() {
        String dir = engineLibraryDir();
        if (dir == null) {
            return super.getMainSharedObject();
        }
        return dir + "/liblauncher.so";
    }

    @Override
    public String[] getArguments() {
        return arguments;
    }

    /** Native library directory of the installed GDroid, or null when it is absent. */
    private String engineLibraryDir() {
        try {
            return getPackageManager().getApplicationInfo("com.gmodvr.flat", 0).nativeLibraryDir;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return null;
        }
    }
}
