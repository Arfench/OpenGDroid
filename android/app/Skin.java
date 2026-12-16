package com.opengdroid.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Visual language of the launcher, matched to GDroid's own screens.
 *
 * <p>Every screen of the original app is drawn in code from the same handful of primitives: a
 * near-black background, a slightly raised panel colour, one hairline rule, condensed uppercase
 * headings and a single accent colour. Keeping the same palette and the same cut-corner button
 * shape makes this launcher look like the one users already know.
 */
final class Skin {
    static final int DIM = 0xFF5B666F;
    static final int ERROR = 0xFFE8604F;
    static final int MUTED = 0xFF8D99A3;
    static final int OK = 0xFF86C96F;
    static final int TEXT = 0xFFE6EAED;

    final int BG = 0xFF0B0E10;
    final int SURFACE = 0xFF12171B;
    final int RAISED = 0xFF1B2227;
    final int LINE = 0xFF232B31;
    final int EDGE = 0xFF38434C;
    final int accent = 0xFF2D9CFF;

    static final Typeface HEAD = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    static final Typeface MONO = Typeface.MONOSPACE;

    private static final int[] PRESSED = {android.R.attr.state_pressed};
    private static final int[] FOCUSED = {android.R.attr.state_focused};
    private static final int[] DISABLED = {-16842910};
    private static final int[] ANY = new int[0];

    final Activity activity;

    Skin(Activity activity) {
        this.activity = activity;
    }

    int dp(float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                activity.getResources().getDisplayMetrics()));
    }

    LinearLayout.LayoutParams below(float dp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(dp);
        return params;
    }

    /** Pads a root view by the system bars, so content clears the status bar and the cutout. */
    static void fitSystemBars(View view) {
        view.setOnApplyWindowInsetsListener((v, windowInsets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets insets = windowInsets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets ime = windowInsets.getInsets(WindowInsets.Type.ime());
                v.setPadding(insets.left, insets.top, insets.right,
                        Math.max(insets.bottom, ime.bottom));
            } else {
                v.setPadding(windowInsets.getSystemWindowInsetLeft(),
                        windowInsets.getSystemWindowInsetTop(),
                        windowInsets.getSystemWindowInsetRight(),
                        windowInsets.getSystemWindowInsetBottom());
            }
            return windowInsets;
        });
    }

    static ScrollView scroller(Context context) {
        ScrollView scrollView = new ScrollView(context);
        scrollView.setDefaultFocusHighlightEnabled(false);
        return scrollView;
    }

    TextView text(CharSequence text, float sp, int color) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setLineSpacing(dp(2.0f), 1.0f);
        return view;
    }

    TextView heading(CharSequence text, float sp) {
        TextView view = text(text, sp, TEXT);
        view.setTypeface(HEAD);
        view.setAllCaps(true);
        view.setLetterSpacing(0.02f);
        return view;
    }

    TextView label(CharSequence text, int color) {
        TextView view = text(text, 10.5f, color);
        view.setTypeface(MONO);
        view.setAllCaps(true);
        view.setLetterSpacing(0.12f);
        return view;
    }

    View rule() {
        View view = new View(activity);
        view.setBackgroundColor(LINE);
        return view;
    }

    LinearLayout.LayoutParams hairline(float dp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1.0f));
        params.topMargin = dp(dp);
        return params;
    }

    /** Section header: accent square, muted uppercase label, then a rule to the right. */
    View section(String title) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(16);
        row.setPadding(0, 0, 0, dp(4.0f));
        View mark = new View(activity);
        mark.setBackgroundColor(accent);
        row.addView(mark, new LinearLayout.LayoutParams(dp(6.0f), dp(6.0f)));
        TextView label = label(title, MUTED);
        label.setPadding(dp(8.0f), 0, dp(10.0f), 0);
        row.addView(label);
        row.addView(rule(), new LinearLayout.LayoutParams(0, dp(1.0f), 1.0f));
        return row;
    }

    /** Raised card with a 2 dp accent bar on the left edge. */
    LinearLayout panel(int edgeColor) {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(edge(SURFACE, edgeColor, true, dp(2.0f)));
        panel.setPadding(dp(14.0f), dp(12.0f), dp(14.0f), dp(12.0f));
        return panel;
    }

    static void mark(View view, int color) {
        ((ColorDrawable) ((LayerDrawable) view.getBackground()).getDrawable(1)).setColor(color);
    }

    LinearLayout row(String title, String subtitle, View right, Runnable onClick) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(16);
        row.setMinimumHeight(dp(50.0f));
        row.setPadding(dp(14.0f), dp(10.0f), dp(12.0f), dp(10.0f));
        Drawable base = new ColorDrawable(0);
        Drawable pressed = new ColorDrawable(RAISED);
        Drawable focused = edge(SURFACE, accent, true, dp(2.0f));
        Drawable choice = onClick == null ? base
                : states(base, pressed, focused, null);
        LayerDrawable background = new LayerDrawable(new Drawable[] {choice, new ColorDrawable(LINE)});
        background.setLayerGravity(1, 87);
        background.setLayerHeight(1, dp(1.0f));
        row.setBackground(background);

        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView primary = text(title, 15.0f, TEXT);
        primary.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        primary.setSingleLine(true);
        texts.addView(primary);
        if (subtitle != null) {
            TextView secondary = text(subtitle, 12.5f, MUTED);
            secondary.setPadding(0, dp(2.0f), 0, 0);
            texts.addView(secondary);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1.0f));

        if (right != null) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.leftMargin = dp(12.0f);
            row.addView(right, params);
        }
        if (onClick != null) {
            row.setFocusable(true);
            row.setClickable(true);
            row.setOnClickListener(v -> onClick.run());
            TextView chevron = text("›", 20.0f, MUTED);
            chevron.setPadding(dp(12.0f), 0, 0, dp(2.0f));
            row.addView(chevron);
        }
        return row;
    }

    TextView tag(String text, int color) {
        TextView view = label(text, color);
        view.setMaxLines(1);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setMaxWidth(dp(180.0f));
        return view;
    }

    Button primary(String text, final Runnable onClick) {
        Button button = button(text, 15.0f, colors(BG, DIM));
        float cut = dp(12.0f);
        button.setBackground(states(
                new Cut(accent, 0, 0, cut),
                new Cut(mix(accent, BG, 0.25f), 0, 0, cut),
                new Cut(accent, TEXT, dp(2.0f), cut),
                new Cut(RAISED, 0, 0, cut)));
        button.setMinHeight(dp(52.0f));
        button.setOnClickListener(v -> onClick.run());
        return button;
    }

    Button secondary(String text, final Runnable onClick) {
        Button button = button(text, 13.0f, colors(TEXT, DIM));
        button.setBackground(outline());
        button.setMinHeight(dp(44.0f));
        button.setOnClickListener(v -> onClick.run());
        return button;
    }

    TextView link(String text, final Runnable onClick) {
        TextView label = label(text, 0);
        label.setTextColor(colors(MUTED, DIM));
        label.setPadding(dp(8.0f), dp(10.0f), dp(8.0f), dp(10.0f));
        label.setBackground(states(new ColorDrawable(0), new ColorDrawable(RAISED),
                new ColorDrawable(SURFACE), null));
        label.setFocusable(true);
        label.setClickable(true);
        label.setOnClickListener(v -> onClick.run());
        return label;
    }

    ProgressBar progress() {
        ProgressBar bar = new ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        LayerDrawable drawable = new LayerDrawable(new Drawable[] {
                new ColorDrawable(LINE), new ClipDrawable(new ColorDrawable(accent), 3, 1)});
        drawable.setId(0, android.R.id.background);
        drawable.setId(1, android.R.id.progress);
        bar.setProgressDrawable(drawable);
        bar.setIndeterminateTintList(ColorStateList.valueOf(accent));
        return bar;
    }

    private Button button(String text, float sp, ColorStateList color) {
        Button button = new Button(activity);
        button.setText(text);
        button.setTextSize(sp);
        button.setTypeface(HEAD);
        button.setAllCaps(true);
        button.setLetterSpacing(0.06f);
        button.setTextColor(color);
        button.setStateListAnimator(null);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(16.0f), 0, dp(16.0f), 0);
        return button;
    }

    Drawable outline() {
        return states(
                new Cut(0, EDGE, dp(1.0f), 0),
                new Cut(RAISED, EDGE, dp(1.0f), 0),
                new Cut(SURFACE, accent, dp(1.0f), 0),
                new Cut(0, LINE, dp(1.0f), 0));
    }

    /**
     * Two stacked layers: a fill and a 2 dp accent bar that can sit on the left edge or on the
     * bottom edge. {@code onLeft == false} puts the bar at the bottom.
     */
    private static LayerDrawable edge(int fill, int barColor, boolean onLeft, int thickness) {
        LayerDrawable drawable = new LayerDrawable(
                new Drawable[] {new ColorDrawable(fill), new ColorDrawable(barColor)});
        if (onLeft) {
            drawable.setLayerGravity(1, 115);
            drawable.setLayerWidth(1, thickness);
        } else {
            drawable.setLayerGravity(1, 87);
            drawable.setLayerHeight(1, thickness);
        }
        return drawable;
    }

    private static StateListDrawable states(Drawable base, Drawable pressed, Drawable focused,
            Drawable disabled) {
        StateListDrawable states = new StateListDrawable();
        if (disabled != null) {
            states.addState(DISABLED, disabled);
        }
        states.addState(PRESSED, pressed);
        states.addState(FOCUSED, focused);
        states.addState(ANY, base);
        return states;
    }

    static ColorStateList colors(int normal, int disabled) {
        return new ColorStateList(new int[][] {DISABLED, ANY}, new int[] {disabled, normal});
    }

    static int mix(int from, int to, float amount) {
        return Color.rgb(
                Math.round(Color.red(from) + ((Color.red(to) - Color.red(from)) * amount)),
                Math.round(Color.green(from) + ((Color.green(to) - Color.green(from)) * amount)),
                Math.round(Color.blue(from) + ((Color.blue(to) - Color.blue(from)) * amount)));
    }

    /**
     * Filled or outlined shape with one corner cut off at 45 degrees — the button silhouette of
     * the original launcher.
     */
    static final class Cut extends Drawable {
        private int alpha = 255;
        private final float cut;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int fillColor;
        private final Path path = new Path();
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int strokeColor;

        Cut(int fillColor, int strokeColor, float strokeWidth, float cut) {
            this.fillColor = fillColor;
            this.strokeColor = strokeColor;
            this.cut = cut;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(strokeWidth);
        }

        @Override
        public void onBoundsChange(Rect rect) {
            float half = stroke.getStrokeWidth() / 2.0f;
            float left = rect.left + half;
            float top = rect.top + half;
            float right = rect.right - half;
            float bottom = rect.bottom - half;
            path.reset();
            path.moveTo(left, top);
            path.lineTo(right, top);
            path.lineTo(right, bottom - cut);
            path.lineTo(right - cut, bottom);
            path.lineTo(left, bottom);
            path.close();
        }

        @Override
        public void draw(Canvas canvas) {
            if (Color.alpha(fillColor) != 0) {
                fill.setColor(fillColor);
                fill.setAlpha((Color.alpha(fillColor) * alpha) / 255);
                canvas.drawPath(path, fill);
            }
            if (stroke.getStrokeWidth() <= 0.0f || Color.alpha(strokeColor) == 0) {
                return;
            }
            stroke.setColor(strokeColor);
            stroke.setAlpha((Color.alpha(strokeColor) * alpha) / 255);
            canvas.drawPath(path, stroke);
        }

        @Override
        public int getOpacity() {
            return -3;
        }

        @Override
        public void setAlpha(int value) {
            alpha = value;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            fill.setColorFilter(filter);
            stroke.setColorFilter(filter);
        }
    }

    /**
     * Opens a sub-screen in the original's shape: a scrollable column capped at 680 dp, a back
     * button, the heading, a description and a hairline rule. Returns the column to fill.
     */
    LinearLayout screen(String title, String description) {
        ScrollView scroller = scroller(activity);
        scroller.setFillViewport(true);
        scroller.setBackgroundColor(BG);
        fitSystemBars(scroller);
        Column column = new Column(activity, dp(680.0f));
        column.setPadding(dp(20.0f), dp(16.0f), dp(20.0f), dp(32.0f));
        scroller.addView(column, new FrameLayout.LayoutParams(-1, -2, 1));
        activity.setContentView(scroller);

        LinearLayout bar = new LinearLayout(activity);
        bar.setGravity(16);
        Button back = button("←", 18.0f, colors(TEXT, DIM));
        back.setPadding(0, 0, 0, 0);
        back.setContentDescription("Back");
        back.setBackground(outline());
        back.setOnClickListener(v -> activity.finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(40.0f), dp(40.0f)));
        TextView heading = heading(title, 24.0f);
        heading.setPadding(dp(14.0f), 0, 0, 0);
        bar.addView(heading);
        column.addView(bar);
        column.addView(text(description, 13.5f, MUTED), below(12.0f));
        column.addView(rule(), hairline(16.0f));
        return column;
    }

    /** Rounded text field: surface fill, edge stroke, accent stroke on focus. */
    EditText input(String value, String hint) {
        EditText field = new EditText(activity);
        field.setText(value);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setTextSize(15.0f);
        field.setTextColor(TEXT);
        field.setHintTextColor(DIM);
        field.setBackground(states(
                new Cut(SURFACE, EDGE, dp(1.0f), 0),
                new Cut(RAISED, EDGE, dp(1.0f), 0),
                new Cut(SURFACE, accent, dp(1.0f), 0),
                null));
        field.setPadding(dp(12.0f), dp(10.0f), dp(12.0f), dp(10.0f));
        return field;
    }

    CheckBox check(String label, boolean checked) {
        CheckBox box = new CheckBox(activity);
        box.setText(label);
        box.setChecked(checked);
        box.setTextColor(TEXT);
        box.setTextSize(14.0f);
        box.setButtonTintList(colors(accent, DIM));
        return box;
    }

    /** A row that acts as a section caption above a group of fields. */
    View caption(String text) {
        TextView view = label(text, MUTED);
        view.setPadding(0, dp(14.0f), 0, dp(6.0f));
        return view;
    }

    /** Vertical column capped at a maximum width, so it stays readable on wide screens. */
    static final class Column extends LinearLayout {
        private final int max;

        Column(Context context, int max) {
            super(context);
            this.max = max;
            setOrientation(LinearLayout.VERTICAL);
        }

        @Override
        public void onMeasure(int widthSpec, int heightSpec) {
            int size = MeasureSpec.getSize(widthSpec);
            if (size > max) {
                widthSpec = MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY);
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }
}
