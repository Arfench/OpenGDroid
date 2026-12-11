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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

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

    /** Surface buffer currently pinned to the engine's video mode; null when it follows the display. */
    private int[] windowBuffer;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        // The engine modules are not part of this APK. Ask for them before anything else, so a
        // launch on a device that has no readable copy fails here, with a reason, instead of
        // inside dlopen after SDL already took the surface.
        EngineLibraries.ensureAvailable(this);

        String sharedRoot = Core.sharedRoot(
                android.os.Environment.getExternalStorageDirectory().getAbsolutePath());

        // The engine reads its paths from the environment, so this must happen before the SDL
        // thread starts on resume.
        applyEnvironment(sharedRoot);
        provisionFonts(sharedRoot);
        arguments = buildArguments(sharedRoot);

        Log.i(TAG, "GameActivity: " + arguments.length + " аргументов движка");
        super.onCreate(savedInstanceState);

        // Pin the surface buffer to the video mode before the SDL thread starts on resume.
        // engineVideoMode() only arrives once the engine is already running, and by then the EGL
        // surface has been created at the full window size — too late to change without a resize.
        fitWindowBuffer(1280, 720);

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
     * Unpacks {@code assets/runtime.zip} into {@code filesDir/runtime} once, and returns it.
     *
     * <p>The engine mounts this directory as an extra GAME search path and takes its Lua root from
     * {@code runtime/lua}. Without it the menu Lua realm loads with three roots instead of four:
     * the menu initialises, renders nothing, and the screen stays black behind the cursor.
     *
     * <p>The archive is verified against {@code assets/runtime.sha256} before it is unpacked, so a
     * truncated or substituted package fails here rather than as an empty menu.
     */
    private File ensureRuntime() {
        File dir = new File(getFilesDir(), "runtime");
        try {
            String expected = readAsset("runtime.sha256").trim();
            File identity = new File(dir, ".identity");
            if (identity.isFile()) {
                String have = new String(Files.readAllBytes(identity.toPath()),
                        StandardCharsets.UTF_8).trim();
                if (have.equals(expected)) {
                    Log.i(TAG, "GameActivity: runtime уже распакован");
                    return dir;
                }
            }

            String actual = sha256OfAsset("runtime.zip");
            if (!actual.equals(expected)) {
                Log.e(TAG, "GameActivity: runtime.zip повреждён: " + actual
                        + " != " + expected);
                return dir;
            }

            File pending = new File(getFilesDir(), "runtime.pending");
            deleteTree(pending);
            if (!pending.mkdirs() && !pending.isDirectory()) {
                Log.e(TAG, "GameActivity: не удалось создать " + pending);
                return dir;
            }
            int files = 0;
            try (ZipInputStream zip = new ZipInputStream(
                    getAssets().open("runtime.zip"))) {
                ZipEntry entry;
                byte[] buf = new byte[65536];
                while ((entry = zip.getNextEntry()) != null) {
                    File target = new File(pending, entry.getName());
                    if (entry.isDirectory()) {
                        target.mkdirs();
                    } else {
                        File parent = target.getParentFile();
                        if (parent != null) {
                            parent.mkdirs();
                        }
                        try (FileOutputStream out = new FileOutputStream(target)) {
                            int n;
                            while ((n = zip.read(buf)) > 0) {
                                out.write(buf, 0, n);
                            }
                        }
                        files++;
                    }
                    zip.closeEntry();
                }
            }
            deleteTree(dir);
            if (!pending.renameTo(dir)) {
                Log.e(TAG, "GameActivity: не удалось переименовать runtime");
                return dir;
            }
            Files.write(new File(dir, ".identity").toPath(),
                    expected.getBytes(StandardCharsets.UTF_8));
            Log.i(TAG, "GameActivity: runtime распакован, файлов " + files);
        } catch (Throwable e) {
            Log.e(TAG, "GameActivity: распаковка runtime не удалась: " + e);
        }
        return dir;
    }

    /** Hex SHA-256 of an asset, streamed so the archive is never held in memory. */
    private String sha256OfAsset(String name) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = getAssets().open(name)) {
            byte[] buf = new byte[262144];
            int n;
            while ((n = in.read(buf)) > 0) {
                digest.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : digest.digest()) {
            sb.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    /** Whole text asset. */
    private String readAsset(String name) throws Exception {
        try (InputStream in = getAssets().open(name)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    /** Recursive delete; a missing path is not an error. */
    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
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
                ensureRuntime().getAbsolutePath(),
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
        android.content.SharedPreferences prefs = getSharedPreferences("settings", 0);
        int width = prefs.getInt("width", 1280);
        int height = prefs.getInt("height", 720);
        int heap = prefs.getInt("heap_mb", 1024);
        boolean vulkan = prefs.getBoolean("vulkan", false);
        Log.i(TAG, "GameActivity: режим " + width + "x" + height + ", heap " + heap
                + " МБ, рендерер " + (vulkan ? "Vulkan" : "OpenGL ES"));
        String args = Core.launchArgsLines(sharedRoot, width, height, true, heap,
                vulkan ? 1 : 0, launchExtras());
        if (args == null || args.isEmpty()) {
            return new String[0];
        }
        return args.split("\n");
    }

    /**
     * User launch arguments, appended after the defaults.
     *
     * <p>An intent extra wins over the stored preference, so a map can be started from adb without
     * touching the launcher UI: {@code am start --es extras "+map gm_construct"}.
     */
    private String launchExtras() {
        String fromIntent = getIntent() == null ? null : getIntent().getStringExtra("extras");
        if (fromIntent != null && !fromIntent.trim().isEmpty()) {
            Log.i(TAG, "GameActivity: аргументы из intent: " + fromIntent);
            return fromIntent;
        }
        String stored = getSharedPreferences("settings", 0).getString("launch_args", "");
        if (stored != null && !stored.trim().isEmpty()) {
            Log.i(TAG, "GameActivity: аргументы из настроек: " + stored);
            return stored;
        }
        return "";
    }

    /**
     * Called by {@code liblauncher.so} through JNI when the engine picks a video mode.
     *
     * <p>Without this the engine logs {@code launcher could not be told} and leaves the EGL
     * surface at the full window size. The engine then renders 1280x720 into a 2164x864 surface
     * and only the first frame reaches the compositor — the screen freezes on a black frame while
     * the engine still reports a healthy frame rate.
     *
     * <p>The original launcher answers this by pinning the SurfaceView buffer to the engine's
     * video mode, and the compositor scales it up. Same contract here.
     */
    public static void engineVideoMode(final int width, final int height) {
        Log.i(TAG, "GameActivity: движок просит видеорежим " + width + "x" + height);
        if (!(mSingleton instanceof GameActivity)) {
            Log.w(TAG, "GameActivity: видеорежим без активного GameActivity — пропуск");
            return;
        }
        final GameActivity activity = (GameActivity) mSingleton;
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                activity.fitWindowBuffer(width, height);
            }
        });
    }

    /**
     * Pins the surface buffer to the engine's video mode when it is smaller than the display.
     *
     * <p>A buffer at the full display size with the engine drawing into a corner leaves the rest
     * undefined, so the surface is fixed to the engine's own resolution and the display scales it.
     */
    private void fitWindowBuffer(int width, int height) {
        if (isFinishing()) {
            return;
        }
        android.graphics.Point display = new android.graphics.Point();
        getWindowManager().getDefaultDisplay().getRealSize(display);
        int[] fixed = WindowBuffer.fixedSize(width, height, display.x, display.y);
        int longSide = Math.max(display.x, display.y);
        int shortSide = Math.min(display.x, display.y);

        if (fixed == null) {
            if (setSurfaceSizeFromLayout()) {
                windowBuffer = null;
                Log.i(TAG, "GameActivity: буфер окна следует за экраном "
                        + longSide + "x" + shortSide);
            }
            return;
        }
        if (java.util.Arrays.equals(fixed, windowBuffer)) {
            return;
        }
        if (setSurfaceFixedSize(fixed[0], fixed[1])) {
            windowBuffer = fixed;
            Log.i(TAG, "GameActivity: буфер окна " + fixed[0] + "x" + fixed[1]
                    + " растянут экраном до " + longSide + "x" + shortSide);
        } else {
            Log.e(TAG, "GameActivity: не удалось зафиксировать буфер окна");
        }
    }

    /**
     * Buffer size that fits the engine's video mode, or null when the mode already fills the
     * display. Mirrors the original launcher's {@code WindowBuffer.fixedSize}.
     */
    private static final class WindowBuffer {
        private WindowBuffer() {
        }

        static int[] fixedSize(int width, int height, int displayWidth, int displayHeight) {
            if (width <= 0 || height <= 0 || displayWidth <= 0 || displayHeight <= 0) {
                return null;
            }
            int modeLong = Math.max(width, height);
            int modeShort = Math.min(width, height);
            int displayLong = Math.max(displayWidth, displayHeight);
            int displayShort = Math.min(displayWidth, displayHeight);
            if (modeLong < displayLong || modeShort < displayShort) {
                return new int[] {modeLong, modeShort};
            }
            return null;
        }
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

    /**
     * Native library directory holding the engine modules, or null when none is usable.
     *
     * <p>The downloaded set is preferred: it lives in this app's own storage, so the loader
     * always accepts it. GDroid's directory is the fallback and is only reported when the
     * loader actually maps its entry libraries — a readable path that the namespace refuses
     * would otherwise be chosen and fail later, far from the cause.
     */
    private String engineLibraryDir() {
        File downloaded = EngineLibraries.readyDirectory(this);
        if (downloaded != null) {
            return downloaded.getAbsolutePath();
        }
        String gdroid = EngineLibraries.gdroidLibraryDir(this);
        if (gdroid != null && EngineLibraries.loads(gdroid)) {
            return gdroid;
        }
        return null;
    }
}
