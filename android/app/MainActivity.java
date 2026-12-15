package com.opengdroid.app;

import android.Manifest;
import android.app.Activity;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageManager;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.opengdroid.core.Core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal launcher screen.
 *
 * <p>Shows what the Rust core resolves for this device: content root, engine command line and the
 * renderer decision. This is the diagnostic half of the launcher; starting the engine needs the
 * game content present, which is checked and reported rather than assumed.
 */
public final class MainActivity extends Activity {
    private static final String TAG = "OpenGDroid";
    private static final int REQ_STORAGE = 1;

    private TextView output;
    private final List<String> lines = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        Button refresh = new Button(this);
        refresh.setText("Обновить");
        refresh.setOnClickListener(v -> runChecks());
        root.addView(refresh);

        Button saveCfg = new Button(this);
        saveCfg.setText("Записать android_settings.cfg");
        saveCfg.setOnClickListener(v -> writeConfig());
        root.addView(saveCfg);

        Button settings = new Button(this);
        settings.setText("Настройки запуска");
        settings.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, SettingsActivity.class)));
        root.addView(settings);

        Button localization = new Button(this);
        localization.setText("Локализация");
        localization.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, LocalizationActivity.class)));
        root.addView(localization);

        Button addons = new Button(this);
        addons.setText("Аддоны");
        addons.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, AddonsActivity.class)));
        root.addView(addons);

        Button download = new Button(this);
        download.setText("Скачать библиотеки движка");
        download.setOnClickListener(v -> downloadLibraries());
        root.addView(download);

        Button start = new Button(this);
        start.setText("Запустить движок");
        start.setOnClickListener(v -> startEngine());
        root.addView(start);

        ScrollView scroll = new ScrollView(this);
        output = new TextView(this);
        output.setTextSize(12);
        output.setTypeface(android.graphics.Typeface.MONOSPACE);
        scroll.addView(output);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
        }

        runChecks();

        // Unattended start for scripted checks:
        // am start -n com.opengdroid.app/.MainActivity --ez autostart true --es extras "+map gm_construct"
        if (getIntent() != null && getIntent().getBooleanExtra("autostart", false)) {
            say("Автозапуск движка по флагу intent");
            render();
            startEngine();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        runChecks();
    }

    /** Resolves everything the launcher needs and shows it. */
    private void runChecks() {
        lines.clear();

        say("Ядро: " + Core.version());
        say("Устройство: " + Build.MANUFACTURER + " " + Build.MODEL
                + " / Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");

        String external = Environment.getExternalStorageDirectory().getAbsolutePath();
        String sharedRoot = Core.sharedRoot(external);
        say("Корень контента: " + sharedRoot);
        File gameDir = new File(sharedRoot, "garrysmod");
        say("Каталог игры: " + gameDir.getAbsolutePath()
                + (gameDir.isDirectory() ? " (найден)" : " (НЕ найден)"));

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int width = Math.max(dm.widthPixels, dm.heightPixels);
        int height = Math.min(dm.widthPixels, dm.heightPixels);

        int vulkanVersion = vulkanVersion();
        say("Vulkan: " + (vulkanVersion >= 4198400
                ? "1.1+ (" + vulkanVersion + ")" : "нет/старый (" + vulkanVersion + ")"));

        String rendererJson = Core.rendererLaunch(getFilesDir().getAbsolutePath(), false, vulkanVersion);
        say("Рендерер: " + rendererJson);

        String cmdline = Core.buildArgs(gameDir.getAbsolutePath(), width, height,
                true, 1024, 0, "");
        say("Команда: " + cmdline);

        sayLibraryStatus();

        sayLaunchPlan(sharedRoot, width, height);

        File addonDir = new File(sharedRoot, "garrysmod/addons");
        File[] entries = addonDir.listFiles();
        int gmaCount = 0;
        int workshopCount = 0;
        if (entries != null) {
            for (File entry : entries) {
                if (entry.isFile() && entry.getName().endsWith(".gma")) {
                    gmaCount++;
                } else if (entry.isDirectory()) {
                    // Steam Workshop items land as numeric directories.
                    workshopCount++;
                }
            }
        }
        say("Аддоны: .gma " + gmaCount + ", workshop-каталогов " + workshopCount);

        render();
    }

    /** Builds the full launch plan and reports readiness plus the environment. */
    private void sayLaunchPlan(String sharedRoot, int width, int height) {
        String nativeLibDir = getApplicationInfo().nativeLibraryDir;
        String engineLibDir = engineLibraryDir();
        String candidates = engineLibDir == null
                ? nativeLibDir
                : nativeLibDir + ":" + engineLibDir;
        if (engineLibDir != null) {
            String where = engineLibDir.startsWith(getFilesDir().getAbsolutePath())
                    ? "скачанный набор"
                    : "из установленного GDroid";
            say("Библиотеки движка: " + engineLibDir + " (" + where + ")");
        } else {
            say("Библиотеки движка: не найдены (ни скачанного набора, ни GDroid)");
        }

        String userDir = new File(getFilesDir(), "user/garrysmod").getAbsolutePath();
        String engineContent = new File(sharedRoot, "common").getAbsolutePath();
        String runtimeVpk = new File(getFilesDir(), "runtime.zip").getAbsolutePath();
        String cacheDir = getCacheDir().getAbsolutePath();

        String json = Core.launchPlan(sharedRoot, "garrysmod", candidates, userDir,
                engineContent, runtimeVpk, cacheDir, width, height, true, 1024, 0, "");

        boolean ready = json != null && json.contains("\"ready\":true");
        say("План запуска: " + (ready ? "готов" : "не готов"));

        if (json == null) {
            say("План запуска: ядро вернуло null");
            return;
        }
        for (String blocker : jsonStrings(json, "blockers")) {
            say("  блокер: " + blocker);
        }
        int missingEntry = jsonStrings(json, "missing_entry_libraries").size();
        int missingEngine = jsonStrings(json, "missing_engine_libraries").size();
        say("  нет библиотек входа: " + missingEntry
                + ", движковых: " + missingEngine);
        say("  env: " + jsonStrings(json, "env").size() + " переменных");

        sayEngineProbe(json);
    }

    /** Loads the entry libraries for real and reports what the loader said. */
    private void sayEngineProbe(String planJson) {
        String dir = jsonString(planJson, "library_dir");
        if (dir == null || dir.isEmpty()) {
            say("Загрузка библиотек: каталог не определён");
            return;
        }

        String json = Core.engineProbe(dir);
        if (json == null) {
            say("Загрузка библиотек: ядро вернуло null");
            return;
        }

        boolean allLoaded = json.contains("\"all_loaded\":true");
        boolean entrySymbol = json.contains("\"entry_symbol\":true");
        say("Загрузка библиотек: " + (allLoaded ? "все загружены" : "есть ошибки")
                + ", LauncherMainAndroid: " + (entrySymbol ? "найден" : "нет"));
        for (String error : jsonStrings(json, "errors")) {
            say("  ошибка загрузки: " + error);
        }
    }

    /**
     * Picks the engine library directory the same way {@code GameActivity} does: the downloaded
     * set first, the installed GDroid package second.
     *
     * <p>This matters more than it looks. The two directories hold files with the same sonames,
     * and once one copy is mapped in this process the loader resolves the other against it — a
     * probe of GDroid's directory after the downloaded set was loaded failed with a missing
     * symbol that is plainly present in the file. Keeping every probe on the directory that the
     * launch will actually use avoids comparing two copies in one process.
     */
    private String engineLibraryDir() {
        File downloaded = EngineLibraries.readyDirectory(this);
        if (downloaded != null) {
            return downloaded.getAbsolutePath();
        }
        String gdroid = EngineLibraries.gdroidLibraryDir(this);
        return gdroid != null && EngineLibraries.loads(gdroid) ? gdroid : null;
    }

    /**
     * Reports where the engine libraries come from and whether the loader accepts them.
     *
     * <p>Presence on disk proves nothing: the loader can refuse a directory that lists fine,
     * so the report says what {@code dlopen} actually answered.
     */
    private void sayLibraryStatus() {
        File downloaded = EngineLibraries.directory(this);
        int present = EngineLibraries.fileCount() - EngineLibraries.missing(downloaded).size();
        say("Библиотеки в приложении: " + present + " из " + EngineLibraries.fileCount()
                + " (" + downloaded.getAbsolutePath() + ")");
        if (!EngineLibraries.abiSupported()) {
            // The published archive is arm64 only; say so instead of offering a download that
            // would unpack and then fail in dlopen with a message about 64 vs 32 bit.
            // SUPPORTED_ABIS lists the hardware: an arm64 phone running this app in a 32-bit
            // process still lists arm64-v8a first, so name the process instead.
            say("ABI: процесс " + (android.os.Process.is64Bit() ? "64-битный" : "32-битный")
                    + " — набора библиотек для этого ABI нет, скачивание недоступно");
            return;
        }

        File ready = EngineLibraries.readyDirectory(this);
        if (ready != null) {
            say("Скачанный набор: полный, грузится: "
                    + (EngineLibraries.loads(ready.getAbsolutePath()) ? "да" : "нет"));
        } else {
            say("Скачанный набор: неполный — нажмите «Скачать библиотеки движка»");
        }
    }

    /** Fetches the engine libraries on a background thread, reporting progress into the log. */
    private void downloadLibraries() {
        say("Скачивание: " + EngineLibraries.releaseUrl());
        render();
        Thread worker = new Thread(() -> {
            try {
                // The callback fires per chunk; log every tenth of the way, not per read.
                final int[] lastLogged = {-1};
                EngineLibraries.download(this, (stage, percent) -> {
                    if (percent >= lastLogged[0] + 10 || percent == 100) {
                        lastLogged[0] = percent;
                        Log.i(TAG, "Скачивание: " + stage + " " + percent + "%");
                    }
                });
                runOnUiThread(() -> {
                    say("Скачивание: готово");
                    runChecks();
                });
            } catch (Throwable e) {
                Log.e(TAG, "Скачивание не удалось", e);
                runOnUiThread(() -> {
                    say("Скачивание не удалось: " + e.getMessage());
                    render();
                });
            }
        }, "engine-libraries");
        worker.start();
    }

    /** Reads one string-valued JSON field; null when absent. */
    private static String jsonString(String json, String field) {
        String marker = "\"" + field + "\":\"";
        int start = json.indexOf(marker);
        if (start < 0) {
            return null;
        }
        start += marker.length();
        int end = json.indexOf('"', start);
        if (end < 0) {
            return null;
        }
        return json.substring(start, end);
    }

    /** Extracts the string items of one JSON array field; empty when absent. */
    private static List<String> jsonStrings(String json, String field) {
        List<String> out = new ArrayList<>();
        int key = json.indexOf("\"" + field + "\":[");
        if (key < 0) {
            return out;
        }
        int start = json.indexOf('[', key) + 1;
        int end = json.indexOf(']', start);
        if (start <= 0 || end < start) {
            return out;
        }
        String body = json.substring(start, end).trim();
        if (body.isEmpty()) {
            return out;
        }
        for (String part : body.split("\",\"")) {
            String value = part;
            if (value.startsWith("\"")) {
                value = value.substring(1);
            }
            if (value.endsWith("\"")) {
                value = value.substring(0, value.length() - 1);
            }
            out.add(value);
        }
        return out;
    }

    /** Reads android.hardware.vulkan.version from the platform feature list. */
    private int vulkanVersion() {
        PackageManager pm = getPackageManager();
        for (FeatureInfo feature : pm.getSystemAvailableFeatures()) {
            if ("android.hardware.vulkan.version".equals(feature.name)) {
                return feature.version;
            }
        }
        return 0;
    }

    /** Starts the engine in its own activity, so a failure here is not fatal. */
    private void startEngine() {
        say("Запуск движка: открываю GameActivity");
        render();
        try {
            android.content.Intent intent = new android.content.Intent(this, GameActivity.class);
            // Forward launch arguments so a map can be started from adb:
            // am start -n com.opengdroid.app/.MainActivity --es extras "+map gm_construct"
            // --ez autostart true
            String extras = getIntent() == null ? null : getIntent().getStringExtra("extras");
            if (extras != null && !extras.trim().isEmpty()) {
                intent.putExtra("extras", extras);
            }
            startActivity(intent);
        } catch (Throwable t) {
            say("Запуск движка: ошибка: " + t);
            render();
        }
    }

    /** Writes the generated config where the engine expects it. */
    private void writeConfig() {
        String sharedRoot = Core.sharedRoot(Environment.getExternalStorageDirectory().getAbsolutePath());
        File cfgDir = new File(sharedRoot, "garrysmod/cfg");
        File cfg = new File(cfgDir, "android_settings.cfg");

        String body = "// Generated by OpenGDroid.\n"
                + "fps_max 60\n"
                + "touch_enable 1\n";

        try {
            if (!cfgDir.isDirectory() && !cfgDir.mkdirs()) {
                say("Не удалось создать " + cfgDir);
                render();
                return;
            }
            try (FileOutputStream out = new FileOutputStream(cfg)) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            say("Записано: " + cfg.getAbsolutePath() + " (" + cfg.length() + " байт)");
        } catch (IOException e) {
            say("Ошибка записи: " + e.getMessage());
        }
        render();
    }

    private void say(String line) {
        lines.add(line);
        Log.i(TAG, line);
    }

    private void render() {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        output.setText(sb.toString());
    }
}
