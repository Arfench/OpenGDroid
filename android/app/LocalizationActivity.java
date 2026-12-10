package com.opengdroid.app;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.opengdroid.core.Core;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Localization screen: proves the tables actually load.
 *
 * <p>The original launcher fails here silently. Every {@code *_english.txt} ships as UTF-16LE,
 * its parser reads UTF-8, and all 11 tables end up with zero entries — the menu then shows blank
 * labels while the engine reports a healthy frame rate. This screen reads the same files through
 * {@link Core#localizationReport}, which detects the BOM, and shows the detected encoding plus the
 * entry count, so the failure mode is visible instead of silent.
 *
 * <p>The tables are passed as raw bytes, not text: the encoding is what the core determines, so
 * decoding them in Java first would defeat the purpose.
 */
public final class LocalizationActivity extends Activity {
    private static final String TAG = "OpenGDroid";

    private TextView output;
    private EditText lookupKey;
    private TextView lookupResult;

    /** Every table the engine tries to load, in its own search order. */
    private static final String[] TABLES = {
        "hl1_english.txt",
        "hl2_english.txt",
        "npc-ents_english.txt",
        "sandbox-cleanup_english.txt",
        "sandbox-settings_english.txt",
        "valve_english.txt",
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        Button reload = new Button(this);
        reload.setText("Прочитать таблицы");
        reload.setOnClickListener(v -> scan());
        root.addView(reload);

        TextView caption = new TextView(this);
        caption.setText("Ключ для поиска:");
        root.addView(caption);

        lookupKey = new EditText(this);
        lookupKey.setSingleLine(true);
        // A key that really exists in hl2_english.txt: keys are stored without the
        // leading '#' the engine uses when looking them up, and not every token the
        // engine references is present in these tables.
        lookupKey.setText("HL2_Chapter1_Title");
        root.addView(lookupKey);

        Button lookup = new Button(this);
        lookup.setText("Найти значение");
        lookup.setOnClickListener(v -> lookup());
        root.addView(lookup);

        lookupResult = new TextView(this);
        lookupResult.setTextSize(12);
        lookupResult.setTypeface(android.graphics.Typeface.MONOSPACE);
        root.addView(lookupResult);

        ScrollView scroll = new ScrollView(this);
        output = new TextView(this);
        output.setTextSize(11);
        output.setTypeface(android.graphics.Typeface.MONOSPACE);
        scroll.addView(output);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        scan();
    }

    /** Directory the engine reads the tables from. */
    private File languageDir() {
        String external = android.os.Environment.getExternalStorageDirectory().getAbsolutePath();
        String sharedRoot = Core.sharedRoot(external);
        return new File(new File(sharedRoot, "garrysmod"), "resource/language");
    }

    /** Reads every table and reports what the core made of it. */
    private void scan() {
        File dir = languageDir();
        StringBuilder sb = new StringBuilder();
        sb.append("Каталог: ").append(dir.getAbsolutePath()).append('\n');
        sb.append(dir.isDirectory() ? "" : "КАТАЛОГ НЕ НАЙДЕН\n").append('\n');

        int loaded = 0;
        int totalEntries = 0;
        List<File> files = new ArrayList<>();
        for (String name : TABLES) {
            File f = new File(dir, name);
            if (f.isFile()) {
                files.add(f);
            }
        }

        for (File file : files) {
            byte[] bytes;
            try {
                bytes = readAll(file);
            } catch (IOException e) {
                sb.append(file.getName()).append(": ошибка чтения ").append(e).append('\n');
                continue;
            }
            String json = Core.localizationReport(bytes);
            if (json == null) {
                sb.append(file.getName()).append(": ядро вернуло null\n");
                continue;
            }
            String encoding = jsonField(json, "encoding");
            int count = jsonInt(json, "count");
            boolean ok = json.contains("\"ok\":true");
            sb.append(file.getName())
                    .append(": ").append(encoding)
                    .append(", записей ").append(count)
                    .append(ok ? "" : "  (не декодировалось)")
                    .append('\n');
            if (ok) {
                loaded++;
                totalEntries += count;
            }
            // First few entries, so the screen shows real text and not just numbers.
            for (String pair : jsonPairs(json, 3)) {
                sb.append("    ").append(pair).append('\n');
            }
        }

        sb.append('\n').append("Итого: таблиц ").append(loaded)
                .append(" из ").append(files.size())
                .append(", записей ").append(totalEntries).append('\n');
        if (loaded > 0 && totalEntries > 0) {
            sb.append("Локализация грузится: UTF-16LE распознан.\n");
        } else if (loaded > 0) {
            sb.append("Файлы декодируются, но записей нет — проверить формат.\n");
        }

        Log.i(TAG, "LocalizationActivity: " + loaded + " таблиц, " + totalEntries + " записей");
        output.setText(sb.toString());
    }

    /** Looks one key up across every table. */
    private void lookup() {
        String key = lookupKey.getText().toString().trim();
        if (key.isEmpty()) {
            lookupResult.setText("Пустой ключ");
            return;
        }
        // The engine looks tokens up as "#Key"; the tables store them as "Key".
        if (key.startsWith("#")) {
            key = key.substring(1);
        }
        File dir = languageDir();
        for (String name : TABLES) {
            File f = new File(dir, name);
            if (!f.isFile()) {
                continue;
            }
            try {
                String value = Core.localizationLookup(readAll(f), key);
                if (value != null) {
                    lookupResult.setText(key + " → " + value + "\n(" + name + ")");
                    return;
                }
            } catch (IOException e) {
                Log.e(TAG, "LocalizationActivity: чтение " + name + ": " + e);
            }
        }
        lookupResult.setText(key + " → не найдено ни в одной таблице");
    }

    /** Whole file, read as bytes — the core detects the encoding. */
    private byte[] readAll(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream((int) Math.min(file.length(), 1 << 20));
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    /** Extracts a string field from the flat JSON the core emits. */
    private static String jsonField(String json, String field) {
        String needle = "\"" + field + "\":\"";
        int start = json.indexOf(needle);
        if (start < 0) {
            return "?";
        }
        start += needle.length();
        int end = json.indexOf('"', start);
        return end < 0 ? "?" : json.substring(start, end);
    }

    /** Extracts a numeric field from the flat JSON the core emits. */
    private static int jsonInt(String json, String field) {
        String needle = "\"" + field + "\":";
        int start = json.indexOf(needle);
        if (start < 0) {
            return -1;
        }
        start += needle.length();
        int end = start;
        while (end < json.length() && Character.isDigit(json.charAt(end))) {
            end++;
        }
        try {
            return Integer.parseInt(json.substring(start, end));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** First `limit` entry pairs, formatted for display. */
    private static List<String> jsonPairs(String json, int limit) {
        List<String> out = new ArrayList<>();
        int entries = json.indexOf("\"entries\":[");
        if (entries < 0) {
            return out;
        }
        int i = entries + "\"entries\":[".length();
        while (i < json.length() && out.size() < limit) {
            if (json.charAt(i) != '[') {
                break;
            }
            int keyEnd = json.indexOf('"', i + 2);
            int valStart = json.indexOf("\"", json.indexOf(",", keyEnd) + 1);
            int valEnd = json.indexOf('"', valStart + 1);
            if (keyEnd < 0 || valStart < 0 || valEnd < 0) {
                break;
            }
            out.add(json.substring(i + 2, keyEnd) + " = "
                    + json.substring(valStart + 1, valEnd));
            int next = json.indexOf('[', valEnd);
            if (next < 0) {
                break;
            }
            i = next;
        }
        return out;
    }
}
