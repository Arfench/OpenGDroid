package com.opengdroid.app;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;

import com.opengdroid.core.Core;

import org.libsdl.app.SDLActivity;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Hosts the Source engine.
 *
 * <p>This is a separate activity on purpose: entering the engine hands the surface and the main
 * loop to SDL, so a failure here must not take the diagnostic screen with it.
 *
 * <p>The engine libraries are not bundled with this app. They are loaded from the installed GDroid
 * package by absolute path — see {@link #engineLibraryDir()}.
 */
public final class GameActivity extends SDLActivity
        implements PixelCopy.OnPixelCopyFinishedListener {
    private static final String TAG = "OpenGDroid";

    /** Broadcast that asks for a frame dump; see {@link #captureFrame()}. */
    private static final String ACTION_CAPTURE = "com.opengdroid.app.CAPTURE";

    /** Argument vector handed to {@code LauncherMainAndroid}. */
    private String[] arguments = new String[0];

    private CaptureReceiver captureReceiver;
    private boolean autoCaptureScheduled;

    // PixelCopy completes asynchronously, so the target bitmap outlives the request call.
    private Bitmap pendingBitmap;
    private int pendingWidth;
    private int pendingHeight;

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
        registerCaptureReceiver();
    }

    /**
     * Listens for a capture request from adb.
     *
     * <p>{@code screencap} returns a black frame for this window: the engine's buffer goes to a
     * DEVICE composition plane, which the compositor-side capture does not read. PixelCopy reads
     * the surface buffer itself, so it shows what the engine actually drew.
     */
    private void registerCaptureReceiver() {
        captureReceiver = new CaptureReceiver(this);
        android.content.IntentFilter filter = new android.content.IntentFilter(ACTION_CAPTURE);
        // API 34 rejects the two-argument form, but RECEIVER_EXPORTED does not exist in the
        // android-12 platform jar this build compiles against. Reflect the three-argument
        // overload and pass the flag by value (Context.RECEIVER_EXPORTED == 0x2).
        try {
            java.lang.reflect.Method method = android.content.Context.class.getMethod(
                    "registerReceiver",
                    android.content.BroadcastReceiver.class,
                    android.content.IntentFilter.class,
                    int.class);
            method.invoke(this, captureReceiver, filter, Integer.valueOf(0x2));
            Log.i(TAG, "GameActivity: приёмник захвата готов (экспортирован)");
            return;
        } catch (Throwable e) {
            Log.w(TAG, "GameActivity: трёхаргументная регистрация недоступна: " + e);
        }
        registerReceiver(captureReceiver, filter);
        Log.i(TAG, "GameActivity: приёмник захвата готов (старый путь)");
    }

    /** Writes one frame of the engine surface to the app's external files directory. */
    private void captureFrame() {
        SurfaceView view = findSurfaceView(getWindow().getDecorView());
        if (view == null || view.getHolder().getSurface() == null
                || !view.getHolder().getSurface().isValid()) {
            Log.e(TAG, "CAPTURE: поверхность движка недоступна");
            return;
        }
        Surface surface = view.getHolder().getSurface();
        int width = view.getWidth();
        int height = view.getHeight();
        if (width <= 0 || height <= 0) {
            Log.e(TAG, "CAPTURE: пустой размер вида " + width + "x" + height);
            return;
        }
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        pendingBitmap = bitmap;
        pendingWidth = width;
        pendingHeight = height;
        try {
            PixelCopy.request(surface, bitmap, this, new android.os.Handler(getMainLooper()));
        } catch (Throwable e) {
            Log.e(TAG, "CAPTURE: исключение PixelCopy: " + e);
        }
        Log.i(TAG, "CAPTURE: запрошен кадр " + width + "x" + height);
    }

    /** PixelCopy callback: the frame is ready only here, never at the request call. */
    @Override
    public void onPixelCopyFinished(int result) {
        Bitmap bitmap = pendingBitmap;
        int width = pendingWidth;
        int height = pendingHeight;
        pendingBitmap = null;
        if (bitmap == null) {
            Log.e(TAG, "CAPTURE: кадр без буфера");
            return;
        }
        if (result != PixelCopy.SUCCESS) {
            Log.e(TAG, "CAPTURE: PixelCopy отказал, код " + result);
            return;
        }
        writeBitmap(bitmap, width, height);
    }

    private void writeBitmap(Bitmap bitmap, int width, int height) {
        File dir = getExternalFilesDir(null);
        if (dir == null) {
            dir = getFilesDir();
        }
        File out = new File(dir, "engine-frame.png");
        try (FileOutputStream stream = new FileOutputStream(out)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
            Log.i(TAG, "CAPTURE: кадр записан " + out.getAbsolutePath() + " "
                    + width + "x" + height);
        } catch (Throwable e) {
            Log.e(TAG, "CAPTURE: запись не удалась: " + e);
        }
    }

    private SurfaceView findSurfaceView(View view) {
        if (view instanceof SurfaceView) {
            return (SurfaceView) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                SurfaceView found = findSurfaceView(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // The surface is valid only once the window is focused; a single automatic dump keeps the
        // check reproducible without a second adb command.
        if (hasFocus && !autoCaptureScheduled) {
            autoCaptureScheduled = true;
            getWindow().getDecorView().postDelayed(new AutoCapture(this), 15000);
        }
    }

    /** One-shot capture request posted after the surface becomes visible. */
    private static final class AutoCapture implements Runnable {
        private final GameActivity activity;

        AutoCapture(GameActivity activity) {
            this.activity = activity;
        }

        @Override
        public void run() {
            activity.captureFrame();
        }
    }

    /** Broadcast receiver that turns an adb broadcast into a frame dump. */
    private static final class CaptureReceiver extends android.content.BroadcastReceiver {
        private final GameActivity activity;

        CaptureReceiver(GameActivity activity) {
            this.activity = activity;
        }

        @Override
        public void onReceive(android.content.Context context, android.content.Intent intent) {
            activity.captureFrame();
        }
    }

    @Override
    public void onDestroy() {
        if (captureReceiver != null) {
            try {
                unregisterReceiver(captureReceiver);
            } catch (Throwable ignored) {
                // Receiver already gone; nothing to clean up.
            }
            captureReceiver = null;
        }
        super.onDestroy();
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
