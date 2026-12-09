package com.opengdroid.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.opengdroid.core.Core;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Settings screen: what the engine is launched with, and what it reads at startup.
 *
 * <p>Two groups of values, both persisted in the {@code settings} preferences the launcher
 * already used:
 *
 * <ul>
 *   <li>Launch arguments — resolution, heap, renderer, user extras. Read by {@code GameActivity}
 *       when it builds the command line.
 *   <li>Config values — {@code fps_max}, touch options, UI scale. Rendered by the Rust core
 *       ({@code launch::config}) and written to {@code android_settings.cfg}, which the engine
 *       executes through {@code +exec}.
 * </ul>
 *
 * <p>The config body is not assembled here: it comes from {@link Core#configLines}, the same
 * generator the Rust side tests. Duplicating the format in Java is how the file on disk and the
 * screen drift apart.
 */
public final class SettingsActivity extends Activity {
    private static final String TAG = "OpenGDroid";
    private static final String PREFS = "settings";

    private EditText widthField;
    private EditText heightField;
    private EditText heapField;
    private EditText extrasField;
    private EditText fpsField;
    private EditText opacityField;
    private EditText uiScaleField;
    private CheckBox vulkanBox;
    private CheckBox joystickBox;
    private CheckBox sprintBox;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        SharedPreferences prefs = getSharedPreferences(PREFS, 0);

        widthField = addField(root, "Ширина", String.valueOf(prefs.getInt("width", 1280)));
        heightField = addField(root, "Высота", String.valueOf(prefs.getInt("height", 720)));
        heapField = addField(root, "Heap, МБ", String.valueOf(prefs.getInt("heap_mb", 1024)));
        extrasField = addField(root, "Аргументы запуска (+map, +connect)",
                prefs.getString("launch_args", ""));

        vulkanBox = addCheck(root, "Vulkan вместо OpenGL ES",
                prefs.getBoolean("vulkan", false));

        fpsField = addField(root, "fps_max", String.valueOf(prefs.getInt("fps_max", 60)));
        opacityField = addField(root, "Прозрачность тача, %",
                String.valueOf(prefs.getInt("touch_opacity", 100)));
        uiScaleField = addField(root, "Масштаб UI, %",
                String.valueOf(prefs.getInt("ui_scale", 100)));
        joystickBox = addCheck(root, "Показывать джойстик",
                prefs.getBoolean("show_joystick", false));
        sprintBox = addCheck(root, "Спринт переключателем",
                prefs.getBoolean("sprint_toggle", false));

        Button save = new Button(this);
        save.setText("Сохранить и записать cfg");
        save.setOnClickListener(v -> save());
        root.addView(save);

        status = new TextView(this);
        status.setTextSize(12);
        status.setTypeface(android.graphics.Typeface.MONOSPACE);
        root.addView(status);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    private EditText addField(LinearLayout parent, String label, String value) {
        TextView caption = new TextView(this);
        caption.setText(label);
        parent.addView(caption);

        EditText field = new EditText(this);
        field.setText(value);
        field.setSingleLine(true);
        parent.addView(field, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return field;
    }

    private CheckBox addCheck(LinearLayout parent, String label, boolean checked) {
        CheckBox box = new CheckBox(this);
        box.setText(label);
        box.setChecked(checked);
        parent.addView(box);
        return box;
    }

    /** Persists every value, then writes the config the engine executes at startup. */
    private void save() {
        int width = number(widthField, 1280, 320, 4096);
        int height = number(heightField, 720, 240, 4096);
        int heap = number(heapField, 1024, 256, 1536);
        int fps = number(fpsField, 60, 15, 240);
        int opacity = number(opacityField, 100, 0, 100);
        int uiScale = number(uiScaleField, 100, 50, 200);
        String extras = extrasField.getText().toString().trim();

        getSharedPreferences(PREFS, 0).edit()
                .putInt("width", width)
                .putInt("height", height)
                .putInt("heap_mb", heap)
                .putString("launch_args", extras)
                .putBoolean("vulkan", vulkanBox.isChecked())
                .putInt("fps_max", fps)
                .putInt("touch_opacity", opacity)
                .putInt("ui_scale", uiScale)
                .putBoolean("show_joystick", joystickBox.isChecked())
                .putBoolean("sprint_toggle", sprintBox.isChecked())
                .apply();

        String body = Core.configLines(fps, opacity, joystickBox.isChecked(),
                sprintBox.isChecked(), uiScale);
        if (body == null || body.isEmpty()) {
            status.setText("Ядро не вернуло конфиг");
            return;
        }

        String sharedRoot = Core.sharedRoot(
                android.os.Environment.getExternalStorageDirectory().getAbsolutePath());
        File cfgDir = new File(sharedRoot, "garrysmod/cfg");
        File cfg = new File(cfgDir, "android_settings.cfg");
        try {
            if (!cfgDir.isDirectory() && !cfgDir.mkdirs()) {
                status.setText("Не удалось создать " + cfgDir);
                return;
            }
            try (FileOutputStream out = new FileOutputStream(cfg)) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            Log.i(TAG, "SettingsActivity: записан " + cfg.getAbsolutePath());
            status.setText("Сохранено.\n" + cfg.getAbsolutePath() + " ("
                    + cfg.length() + " байт)\n\n" + body);
        } catch (IOException e) {
            Log.e(TAG, "SettingsActivity: запись не удалась: " + e);
            status.setText("Ошибка записи: " + e.getMessage());
        }
    }

    /** Parses a field, clamping it and writing the clamped value back. */
    private int number(EditText field, int fallback, int min, int max) {
        String raw = field.getText().toString().trim();
        int value;
        try {
            value = raw.isEmpty() ? fallback : Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            value = fallback;
        }
        value = Math.max(min, Math.min(max, value));
        field.setText(String.valueOf(value));
        return value;
    }
}
