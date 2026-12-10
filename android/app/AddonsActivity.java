package com.opengdroid.app;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.opengdroid.core.Core;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.json.JSONObject;

/**
 * Addons screen: what is installed and what the core makes of it.
 *
 * <p>Garry's Mod addons come in two shapes and this screen handles both, because the install on
 * this device uses both:
 *
 * <ul>
 *   <li>A <b>{@code .gma} archive</b> — parsed by {@link Core#gmaInfo}, which reports the header
 *       (title, author, version) and, more importantly, how many of the archive's paths the
 *       content whitelist accepts or rejects. That check is why the parser exists: a {@code .gma}
 *       can name engine libraries or escape the addon directory, and those must not be mounted.
 *   <li>An <b>unpacked directory</b> with a {@code workshop.json} — what the Workshop download
 *       produces. The core has nothing to parse here, so the metadata is read from that file.
 * </ul>
 *
 * <p>Only the summary is shown: titles, sizes and the whitelist verdict. The screen is for
 * answering "what is installed and is any of it rejected", not for browsing contents.
 */
public final class AddonsActivity extends Activity {
    private static final String TAG = "OpenGDroid";

    private TextView output;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        Button reload = new Button(this);
        reload.setText("Перечитать аддоны");
        reload.setOnClickListener(v -> scan());
        root.addView(reload);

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

    /** The addon directory the engine reads. */
    private File addonsDir() {
        String external = android.os.Environment.getExternalStorageDirectory().getAbsolutePath();
        String sharedRoot = Core.sharedRoot(external);
        return new File(new File(sharedRoot, "garrysmod"), "addons");
    }

    /** Lists every addon in both shapes and reports the whitelist verdict for archives. */
    private void scan() {
        File dir = addonsDir();
        StringBuilder sb = new StringBuilder();
        sb.append("Каталог: ").append(dir.getAbsolutePath()).append('\n');

        File[] children = dir.listFiles();
        if (children == null || children.length == 0) {
            sb.append(dir.isDirectory()
                    ? "Аддонов нет.\n"
                    : "КАТАЛОГ НЕ НАЙДЕН\n");
            output.setText(sb.toString());
            return;
        }
        Arrays.sort(children, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        int archives = 0;
        int folders = 0;
        int rejected = 0;
        List<String> problems = new ArrayList<>();

        for (File child : children) {
            String name = child.getName();
            if (child.isDirectory()) {
                folders++;
                JSONObject meta = readWorkshopJson(new File(child, "workshop.json"));
                String title = meta == null ? "(нет workshop.json)"
                        : meta.optString("title", "(без названия)");
                String type = meta == null ? "?" : meta.optString("type", "?");
                long size = meta == null ? 0 : meta.optLong("size", 0);
                sb.append("\n[каталог] ").append(name).append('\n');
                sb.append("  ").append(title).append('\n');
                sb.append("  тип: ").append(type);
                if (size > 0) {
                    sb.append(", размер: ").append(size / 1024).append(" КБ");
                }
                sb.append('\n');
            } else if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".gma")) {
                archives++;
                sb.append("\n[архив] ").append(name).append('\n');
                String json = null;
                try {
                    json = Core.gmaInfo(readAll(child));
                } catch (IOException e) {
                    problems.add(name + ": " + e.getMessage());
                    sb.append("  ошибка чтения\n");
                    continue;
                }
                if (json == null) {
                    // The core returns null for anything that is not a plain GMA — a compressed
                    // container, or a file that is not an addon at all.
                    sb.append("  не разобран: не простой GMA (сжатый контейнер?)\n");
                    problems.add(name + ": не простой GMA");
                    continue;
                }
                try {
                    JSONObject o = new JSONObject(json);
                    sb.append("  ").append(o.optString("title", "(без названия)")).append('\n');
                    sb.append("  автор: ").append(o.optString("author", "-")).append('\n');
                    sb.append("  версия: ").append(o.optInt("version", 0))
                            .append(", addon_version: ").append(o.optInt("addon_version", 0))
                            .append('\n');
                    int allowed = o.optInt("allowed", 0);
                    int rej = o.optInt("rejected", 0);
                    rejected += rej;
                    sb.append("  файлов: ").append(o.optInt("files", 0))
                            .append(", разрешено: ").append(allowed)
                            .append(", отвергнуто: ").append(rej).append('\n');
                    if (rej > 0) {
                        sb.append("  ВНИМАНИЕ: часть путей не пройдёт белый список\n");
                        problems.add(name + ": " + rej + " отвергнутых путей");
                    }
                } catch (Exception e) {
                    sb.append("  разбор ответа ядра не удался: ").append(e).append('\n');
                    problems.add(name + ": плохой ответ ядра");
                }
            }
        }

        sb.append("\nИтого: архивов ").append(archives)
                .append(", каталогов ").append(folders).append('\n');
        if (rejected > 0) {
            sb.append("Отвергнутых путей всего: ").append(rejected).append('\n');
        }
        if (!problems.isEmpty()) {
            sb.append("\nПроблемы:\n");
            for (String p : problems) {
                sb.append("  - ").append(p).append('\n');
            }
        }

        Log.i(TAG, "AddonsActivity: архивов " + archives + ", каталогов " + folders
                + ", отвергнуто путей " + rejected);
        output.setText(sb.toString());
    }

    /** Parses {@code workshop.json}, or null when absent or malformed. */
    private JSONObject readWorkshopJson(File file) {
        if (!file.isFile()) {
            return null;
        }
        try {
            return new JSONObject(new String(readAll(file), "UTF-8"));
        } catch (Exception e) {
            Log.w(TAG, "AddonsActivity: " + file + ": " + e);
            return null;
        }
    }

    /** Whole file as bytes; archives are handed to the core unparsed. */
    private byte[] readAll(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream((int) Math.min(file.length(), 1 << 22));
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
