package com.opengdroid.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.Log;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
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

        Skin skin = new Skin(this);
        LinearLayout column = skin.screen("Display & controls",
                "What the engine is launched with, and what it reads at startup.");

        SharedPreferences prefs = getSharedPreferences(PREFS, 0);

        column.addView(skin.caption("Launch"));
        widthField = addField(skin, column, "Width",
                String.valueOf(prefs.getInt("width", 1280)));
        heightField = addField(skin, column, "Height",
                String.valueOf(prefs.getInt("height", 720)));
        heapField = addField(skin, column, "Heap, MB",
                String.valueOf(prefs.getInt("heap_mb", 1024)));
        extrasField = addField(skin, column, "Launch arguments (+map, +connect)",
                prefs.getString("launch_args", ""));
        vulkanBox = skin.check("Vulkan instead of OpenGL ES", prefs.getBoolean("vulkan", false));
        column.addView(vulkanBox, skin.below(6.0f));

        column.addView(skin.caption("Config"));
        fpsField = addField(skin, column, "fps_max",
                String.valueOf(prefs.getInt("fps_max", 60)));
        opacityField = addField(skin, column, "Touch opacity, %",
                String.valueOf(prefs.getInt("touch_opacity", 100)));
        uiScaleField = addField(skin, column, "UI scale, %",
                String.valueOf(prefs.getInt("ui_scale", 100)));
        joystickBox = skin.check("Show joystick", prefs.getBoolean("show_joystick", false));
        column.addView(joystickBox, skin.below(6.0f));
        sprintBox = skin.check("Sprint as toggle", prefs.getBoolean("sprint_toggle", false));
        column.addView(sprintBox, skin.below(16.0f));

        column.addView(skin.primary("Save & write cfg", this::save), skin.below(12.0f));

        status = skin.text("", 12.0f, Skin.MUTED);
        status.setTypeface(Typeface.MONOSPACE);
        column.addView(status, skin.below(8.0f));
    }

    private EditText addField(Skin skin, LinearLayout column, String caption, String value) {
        TextView label = skin.label(caption, Skin.MUTED);
        label.setPadding(0, skin.dp(12.0f), 0, skin.dp(4.0f));
        column.addView(label);
        EditText field = skin.input(value, "");
        column.addView(field, new LinearLayout.LayoutParams(-1, -2));
        return field;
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
            status.setText("Core returned no config");
            return;
        }

        String sharedRoot = Core.sharedRoot(
                android.os.Environment.getExternalStorageDirectory().getAbsolutePath());
        File cfgDir = new File(sharedRoot, "garrysmod/cfg");
        File cfg = new File(cfgDir, "android_settings.cfg");
        try {
            if (!cfgDir.isDirectory() && !cfgDir.mkdirs()) {
                status.setText("Could not create " + cfgDir);
                return;
            }
            try (FileOutputStream out = new FileOutputStream(cfg)) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            Log.i(TAG, "SettingsActivity: записан " + cfg.getAbsolutePath());
            status.setText("Saved.\n" + cfg.getAbsolutePath() + " ("
                    + cfg.length() + " bytes)\n\n" + body);
        } catch (IOException e) {
            Log.e(TAG, "SettingsActivity: запись не удалась: " + e);
            status.setText("Write failed: " + e.getMessage());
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
