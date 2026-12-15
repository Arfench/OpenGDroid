package com.opengdroid.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.opengdroid.core.Core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Launcher screen, laid out like GDroid's own.
 *
 * <p>The original app draws its screens in code: a header with the app name and a subtitle, a
 * status card with a coloured left edge, one column of session controls (map, Play, a row of
 * secondary buttons) and a tools column built from labeled sections of rows. This screen keeps
 * that arrangement so the launcher looks like the one users know, and keeps every action this
 * build actually implements.
 *
 * <p>All engine checks still run and still log under the {@code OpenGDroid} tag; the full list is
 * available from the Diagnostics row.
 */
public final class MainActivity extends Activity {
    private static final String TAG = "OpenGDroid";
    private static final int REQ_STORAGE = 1;
    private static final String PREFS = "settings";
    private static final String DEFAULT_MAP = "gm_construct";

    private Skin skin;
    private final List<String> lines = new ArrayList<>();

    private LinearLayout statusPanel;
    private TextView statusLabel;
    private TextView statusText;
    private ProgressBar statusProgress;
    private TextView mapTag;
    private TextView librariesTag;

    private String sharedRoot;
    private String currentMap;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        skin = new Skin(this);
        SharedPreferences prefs = getSharedPreferences(PREFS, 0);
        currentMap = prefs.getString("gmod_map", DEFAULT_MAP);
        sharedRoot = Core.sharedRoot(Environment.getExternalStorageDirectory().getAbsolutePath());

        buildUi();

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
            launch(intentExtras());
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        runChecks();
    }

    // ---- layout, in the same shapes as GDroid's launcher ----

    private void buildUi() {
        boolean wide = getResources().getConfiguration().screenWidthDp >= 640;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(skin.BG);
        Skin.fitSystemBars(root);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        root.addView(outer, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        if (wide) {
            LinearLayout headerWrap = new LinearLayout(this);
            headerWrap.setGravity(Gravity.BOTTOM);
            headerWrap.setPadding(skin.dp(24), skin.dp(12), skin.dp(24), 0);
            LinearLayout.LayoutParams headerParams = new LinearLayout.LayoutParams(0, -2, 1.0f);
            headerParams.bottomMargin = skin.dp(10);
            headerWrap.addView(header(24.0f), headerParams);
            outer.addView(headerWrap);
            outer.addView(skin.rule(), skin.hairline(0.0f));

            LinearLayout panes = new LinearLayout(this);
            outer.addView(panes, new LinearLayout.LayoutParams(-1, 0, 1.0f));
            LinearLayout left = pane(panes);
            panes.addView(skin.rule(), new LinearLayout.LayoutParams(skin.dp(1.0f), -1));
            LinearLayout right = pane(panes);
            addSession(left);
            addTools(right);
        } else {
            ScrollView scroller = Skin.scroller(this);
            outer.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1.0f));
            LinearLayout column = new Skin.Column(this, skin.dp(640));
            column.setPadding(skin.dp(20), skin.dp(20), skin.dp(20), skin.dp(28));
            scroller.addView(column, new FrameLayout.LayoutParams(-1, -2, 1));
            column.addView(header(30.0f));
            column.addView(skin.rule(), skin.hairline(16.0f));
            column.addView(new View(this), new LinearLayout.LayoutParams(-1, skin.dp(16)));
            addSession(column);
            column.addView(new View(this), new LinearLayout.LayoutParams(-1, skin.dp(28)));
            addTools(column);
        }
    }

    private LinearLayout pane(LinearLayout parent) {
        ScrollView scroller = Skin.scroller(this);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(skin.dp(24), skin.dp(18), skin.dp(24), skin.dp(24));
        scroller.addView(column);
        parent.addView(scroller, new LinearLayout.LayoutParams(0, -1, 1.0f));
        return column;
    }

    private View header(float headingSize) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        ApplicationInfo info = getApplicationInfo();
        CharSequence name = info.loadLabel(getPackageManager());
        header.addView(skin.heading(name, headingSize));
        header.addView(skin.label("Garry's Mod // flatscreen runtime", skin.accent),
                skin.below(2.0f));
        return header;
    }

    /** Status card and the session controls: map, Play, secondary buttons. */
    private void addSession(LinearLayout column) {
        statusPanel = skin.panel(Skin.DIM);
        statusLabel = skin.label("", Skin.DIM);
        statusPanel.addView(statusLabel);
        statusText = skin.text("Checking game files…", 14.0f, Skin.TEXT);
        statusPanel.addView(statusText, skin.below(4.0f));
        statusProgress = skin.progress();
        statusProgress.setMax(100);
        statusProgress.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressParams = skin.below(10.0f);
        progressParams.height = skin.dp(3.0f);
        statusPanel.addView(statusProgress, progressParams);
        column.addView(statusPanel, skin.below(0.0f));

        mapTag = skin.tag(currentMap, Skin.MUTED);
        column.addView(skin.row("Map", null, mapTag, this::chooseMap), skin.below(4.0f));

        column.addView(skin.primary("Play", this::play), skin.below(16.0f));

        LinearLayout buttons = new LinearLayout(this);
        buttons.addView(skin.secondary("Main menu", () -> launch("")),
                new LinearLayout.LayoutParams(0, -2, 1.0f));
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -2, 1.0f);
        right.leftMargin = skin.dp(8.0f);
        buttons.addView(skin.secondary("LAN multiplayer", this::connectDialog), right);
        column.addView(buttons, skin.below(8.0f));
    }

    /** Sectioned tools column: everything this build implements, in GDroid's row style. */
    private void addTools(LinearLayout column) {
        column.addView(skin.section("Downloads & mods"));

        librariesTag = skin.tag("…", Skin.MUTED);
        column.addView(skin.row("Engine libraries",
                "Engine modules for this ABI, fetched from the release asset.",
                librariesTag, this::downloadLibraries));

        column.addView(skin.row("Mod manager",
                "Installed addons and what the content whitelist makes of them.",
                null, () -> startActivity(new Intent(this, AddonsActivity.class))));

        column.addView(skin.section("Local game files"), skin.below(28.0f));

        column.addView(skin.row("Write android_settings.cfg",
                "fps_max 60, touch_enable 1 into garrysmod/cfg.",
                null, this::writeConfig));

        column.addView(skin.row("Localization",
                "Search the game's language tables by key.",
                null, () -> startActivity(new Intent(this, LocalizationActivity.class))));

        column.addView(skin.section("Settings & tools"), skin.below(28.0f));

        column.addView(skin.row("Display & controls",
                "Resolution, heap, renderer, launch arguments and touch.",
                null, () -> startActivity(new Intent(this, SettingsActivity.class))));

        column.addView(skin.row("Diagnostics",
                "Content root, command line, loader verdicts.",
                null, this::showDiagnostics));

        column.addView(skin.row("Refresh checks",
                "Re-read the content root and probe the engine libraries.",
                null, this::runChecks));
    }

    // ---- actions ----

    private String intentExtras() {
        return getIntent() == null ? null : getIntent().getStringExtra("extras");
    }

    /** Starts the engine with extra command-line arguments; empty extras start the main menu. */
    private void launch(String extras) {
        try {
            Intent intent = new Intent(this, GameActivity.class);
            if (extras != null && !extras.trim().isEmpty()) {
                intent.putExtra("extras", extras);
            }
            startActivity(intent);
        } catch (Throwable t) {
            say("Запуск движка: ошибка: " + t);
            statusText.setText("Could not start the engine: " + t);
        }
    }

    private void play() {
        SharedPreferences prefs = getSharedPreferences(PREFS, 0);
        String startAt = prefs.getString("gmod_start_at", "map");
        if ("menu".equals(startAt)) {
            launch("");
        } else {
            launch("+map " + currentMap);
        }
    }

    private void chooseMap() {
        File mapsDir = new File(new File(sharedRoot, "garrysmod"), "maps");
        List<String> items = new ArrayList<>();
        items.add("Main menu");
        File[] files = mapsDir.listFiles();
        if (files != null) {
            List<String> names = new ArrayList<>();
            for (File f : files) {
                String name = f.getName();
                if (name.endsWith(".bsp")) {
                    names.add(name.substring(0, name.length() - 4));
                }
            }
            Collections.sort(names);
            items.addAll(names);
        }
        SharedPreferences prefs = getSharedPreferences(PREFS, 0);
        boolean menu = "menu".equals(prefs.getString("gmod_start_at", "map"));
        int checked = menu ? 0 : Math.max(0, items.indexOf(currentMap));
        new AlertDialog.Builder(this)
                .setTitle("Start at")
                .setSingleChoiceItems(items.toArray(new String[0]), checked, (dialog, which) -> {
                    SharedPreferences.Editor edit = prefs.edit();
                    if (which == 0) {
                        edit.putString("gmod_start_at", "menu");
                    } else {
                        currentMap = items.get(which);
                        edit.putString("gmod_start_at", "map");
                        edit.putString("gmod_map", currentMap);
                        if (mapTag != null) {
                            mapTag.setText(currentMap);
                        }
                    }
                    edit.apply();
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void connectDialog() {
        EditText input = new EditText(this);
        input.setHint("192.168.1.10:27015");
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(skin.dp(20), skin.dp(8), skin.dp(20), 0);
        wrap.addView(input, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this)
                .setTitle("Connect to a server")
                .setView(wrap)
                .setPositiveButton("Connect", (dialog, which) -> {
                    String address = input.getText().toString().trim();
                    if (!address.isEmpty()) {
                        launch("+connect " + address);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showDiagnostics() {
        TextView view = new TextView(this);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setTextSize(11);
        int pad = skin.dp(16);
        view.setPadding(pad, pad, pad, pad);
        view.setText(String.join("\n", lines));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(view);
        new AlertDialog.Builder(this)
                .setTitle("Diagnostics")
                .setView(scroll)
                .setPositiveButton("Close", null)
                .show();
    }

    // ---- diagnostics, unchanged in substance ----

    /** Resolves everything the launcher needs and shows it. */
    private void runChecks() {
        lines.clear();

        say("Ядро: " + Core.version());
        say("Устройство: " + Build.MANUFACTURER + " " + Build.MODEL
                + " / Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");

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

        boolean planReady = sayLaunchPlan(width, height);

        File addonDir = new File(sharedRoot, "garrysmod/addons");
        File[] entries = addonDir.listFiles();
        int gmaCount = 0;
        int workshopCount = 0;
        if (entries != null) {
            for (File entry : entries) {
                if (entry.isFile() && entry.getName().endsWith(".gma")) {
                    gmaCount++;
                } else if (entry.isDirectory()) {
                    workshopCount++;
                }
            }
        }
        say("Аддоны: .gma " + gmaCount + ", workshop-каталогов " + workshopCount);

        updateStatus(gameDir, planReady);
    }

    private void updateStatus(File gameDir, boolean planReady) {
        if (statusLabel == null) {
            return;
        }
        boolean ready = gameDir.isDirectory() && planReady;
        if (ready) {
            statusLabel.setText("READY · EXTERNAL FOLDER");
            statusLabel.setTextColor(Skin.OK);
            Skin.mark(statusPanel, Skin.OK);
            statusText.setText("Ready to play from " + sharedRoot);
        } else {
            statusLabel.setText("NOT READY");
            statusLabel.setTextColor(Skin.ERROR);
            Skin.mark(statusPanel, Skin.ERROR);
            statusText.setText(gameDir.isDirectory()
                    ? "Game files found, but the launch plan is blocked — see Diagnostics."
                    : "Game folder not found at " + gameDir.getAbsolutePath());
        }
    }

    /** Builds the full launch plan and reports readiness plus the environment. */
    private boolean sayLaunchPlan(int width, int height) {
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
            return false;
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
        return ready;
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
     */
    private String engineLibraryDir() {
        File downloaded = EngineLibraries.readyDirectory(this);
        if (downloaded != null) {
            return downloaded.getAbsolutePath();
        }
        String gdroid = EngineLibraries.gdroidLibraryDir(this);
        return gdroid != null && EngineLibraries.loads(gdroid) ? gdroid : null;
    }

    /** Reports where the engine libraries come from and whether the loader accepts them. */
    private void sayLibraryStatus() {
        File downloaded = EngineLibraries.directory(this);
        int present = EngineLibraries.fileCount() - EngineLibraries.missing(downloaded).size();
        say("Библиотеки в приложении: " + present + " из " + EngineLibraries.fileCount()
                + " (" + downloaded.getAbsolutePath() + ")");
        if (librariesTag != null) {
            librariesTag.setText(present + " / " + EngineLibraries.fileCount());
            librariesTag.setTextColor(present == EngineLibraries.fileCount()
                    ? Skin.OK : Skin.MUTED);
        }
        if (!EngineLibraries.abiSupported()) {
            say("ABI: процесс " + (android.os.Process.is64Bit() ? "64-битный" : "32-битный")
                    + " — набора библиотек для этого ABI нет, скачивание недоступно");
            return;
        }

        File ready = EngineLibraries.readyDirectory(this);
        if (ready != null) {
            say("Скачанный набор: полный, грузится: "
                    + (EngineLibraries.loads(ready.getAbsolutePath()) ? "да" : "нет"));
        } else {
            say("Скачанный набор: неполный — нажмите «Engine libraries»");
        }
    }

    /** Fetches the engine libraries on a background thread, reporting progress on the panel. */
    private void downloadLibraries() {
        if (!EngineLibraries.abiSupported()) {
            statusText.setText("No engine library set exists for this ABI.");
            return;
        }
        if (statusProgress != null) {
            statusProgress.setVisibility(View.VISIBLE);
            statusProgress.setProgress(0);
        }
        say("Скачивание: " + EngineLibraries.releaseUrl());
        Thread worker = new Thread(() -> {
            try {
                final int[] lastLogged = {-1};
                EngineLibraries.download(this, (stage, percent) -> {
                    if (percent >= lastLogged[0] + 10 || percent == 100) {
                        lastLogged[0] = percent;
                        Log.i(TAG, "Скачивание: " + stage + " " + percent + "%");
                    }
                    runOnUiThread(() -> {
                        if (statusProgress != null) {
                            statusProgress.setProgress(percent);
                        }
                        if (statusText != null) {
                            statusText.setText("Downloading engine libraries: " + percent + "%");
                        }
                    });
                });
                runOnUiThread(() -> {
                    say("Скачивание: готово");
                    if (statusProgress != null) {
                        statusProgress.setVisibility(View.GONE);
                    }
                    runChecks();
                });
            } catch (Throwable e) {
                Log.e(TAG, "Скачивание не удалось", e);
                runOnUiThread(() -> {
                    say("Скачивание не удалось: " + e.getMessage());
                    if (statusProgress != null) {
                        statusProgress.setVisibility(View.GONE);
                    }
                    if (statusText != null) {
                        statusText.setText("Engine library download failed: " + e.getMessage());
                    }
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

    /** Writes the generated config where the engine expects it. */
    private void writeConfig() {
        File cfgDir = new File(sharedRoot, "garrysmod/cfg");
        File cfg = new File(cfgDir, "android_settings.cfg");

        String body = "// Generated by OpenGDroid.\n"
                + "fps_max 60\n"
                + "touch_enable 1\n";

        try {
            if (!cfgDir.isDirectory() && !cfgDir.mkdirs()) {
                say("Не удалось создать " + cfgDir);
                statusText.setText("Could not create " + cfgDir);
                return;
            }
            try (FileOutputStream out = new FileOutputStream(cfg)) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            say("Записано: " + cfg.getAbsolutePath() + " (" + cfg.length() + " байт)");
            statusText.setText("Wrote " + cfg.getAbsolutePath());
        } catch (IOException e) {
            say("Ошибка записи: " + e.getMessage());
            statusText.setText("Write failed: " + e.getMessage());
        }
    }

    private void say(String line) {
        lines.add(line);
        Log.i(TAG, line);
    }
}
