package am.hourlimit;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Оформление в духе Material 3 на обычных View, без AndroidX.
 * Цвета — системная динамическая палитра (Android 14+ имена ролей system_*_light/_dark), иначе статичная.
 * Числа: карточки 12dp, диалоги 28dp, шкала шрифтов M3 (docs MDC-Android на GitHub).
 * Кнопки 40dp высотой и полностью скруглённые — по памяти, страница M3 не загрузилась.
 */
final class UI {
    final Context c;
    final boolean dark;
    final int primary, onPrimary, primaryContainer, onPrimaryContainer;
    final int secondaryContainer, onSecondaryContainer;
    final int surface, onSurface, onSurfaceVariant, outline, outlineVariant;
    final int containerLow, container, containerHigh, containerHighest;
    final int error;

    UI(Context c) {
        this.c = c;
        dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (Build.VERSION.SDK_INT >= 34) {
            primary = col(dark ? android.R.color.system_primary_dark : android.R.color.system_primary_light);
            onPrimary = col(dark ? android.R.color.system_on_primary_dark : android.R.color.system_on_primary_light);
            primaryContainer = col(dark ? android.R.color.system_primary_container_dark : android.R.color.system_primary_container_light);
            onPrimaryContainer = col(dark ? android.R.color.system_on_primary_container_dark : android.R.color.system_on_primary_container_light);
            secondaryContainer = col(dark ? android.R.color.system_secondary_container_dark : android.R.color.system_secondary_container_light);
            onSecondaryContainer = col(dark ? android.R.color.system_on_secondary_container_dark : android.R.color.system_on_secondary_container_light);
            surface = col(dark ? android.R.color.system_surface_dark : android.R.color.system_surface_light);
            onSurface = col(dark ? android.R.color.system_on_surface_dark : android.R.color.system_on_surface_light);
            onSurfaceVariant = col(dark ? android.R.color.system_on_surface_variant_dark : android.R.color.system_on_surface_variant_light);
            outline = col(dark ? android.R.color.system_outline_dark : android.R.color.system_outline_light);
            outlineVariant = col(dark ? android.R.color.system_outline_variant_dark : android.R.color.system_outline_variant_light);
            containerLow = col(dark ? android.R.color.system_surface_container_low_dark : android.R.color.system_surface_container_low_light);
            container = col(dark ? android.R.color.system_surface_container_dark : android.R.color.system_surface_container_light);
            containerHigh = col(dark ? android.R.color.system_surface_container_high_dark : android.R.color.system_surface_container_high_light);
            containerHighest = col(dark ? android.R.color.system_surface_container_highest_dark : android.R.color.system_surface_container_highest_light);
            error = col(dark ? android.R.color.system_error_dark : android.R.color.system_error_light);
        } else {
            // Статичная базовая палитра M3 (baseline, фиолетовая).
            primary = dark ? 0xFFD0BCFF : 0xFF6750A4;
            onPrimary = dark ? 0xFF381E72 : 0xFFFFFFFF;
            primaryContainer = dark ? 0xFF4F378B : 0xFFEADDFF;
            onPrimaryContainer = dark ? 0xFFEADDFF : 0xFF21005D;
            secondaryContainer = dark ? 0xFF4A4458 : 0xFFE8DEF8;
            onSecondaryContainer = dark ? 0xFFE8DEF8 : 0xFF1D192B;
            surface = dark ? 0xFF141218 : 0xFFFEF7FF;
            onSurface = dark ? 0xFFE6E0E9 : 0xFF1D1B20;
            onSurfaceVariant = dark ? 0xFFCAC4D0 : 0xFF49454F;
            outline = dark ? 0xFF938F99 : 0xFF79747E;
            outlineVariant = dark ? 0xFF49454F : 0xFFCAC4D0;
            containerLow = dark ? 0xFF1D1B20 : 0xFFF7F2FA;
            container = dark ? 0xFF211F26 : 0xFFF3EDF7;
            containerHigh = dark ? 0xFF2B2930 : 0xFFECE6F0;
            containerHighest = dark ? 0xFF36343B : 0xFFE6E0E9;
            error = dark ? 0xFFF2B8B5 : 0xFFB3261E;
        }
    }

    private int col(int id) {
        return c.getColor(id);
    }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    // ---------- текст по шкале M3 ----------

    static final int HEADLINE_M = 28, HEADLINE_S = 24, TITLE_L = 22, TITLE_M = 16, TITLE_S = 14,
            BODY_L = 16, BODY_M = 14, BODY_S = 12, LABEL_L = 14;

    TextView text(String s, int sp, boolean medium, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    // ---------- формы ----------

    GradientDrawable shape(int fill, float radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        return g;
    }

    /** Заполненная карточка M3: surfaceContainerHighest, скругление 12dp, отступ 16dp. */
    LinearLayout card() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(shape(containerHigh, 12, 0));
        l.setPadding(dp(16), dp(16), dp(16), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        l.setLayoutParams(lp);
        return l;
    }

    // ---------- кнопки ----------

    static final int FILLED = 0, TONAL = 1, OUTLINED = 2, TEXT = 3;

    Button button(String s, int kind, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_L);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(40));
        b.setMinimumHeight(dp(40));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(kind == TEXT ? 12 : 24), 0, dp(kind == TEXT ? 12 : 24), 0);
        int fill, fg, stroke = 0;
        switch (kind) {
            case FILLED: fill = primary; fg = onPrimary; break;
            case TONAL: fill = secondaryContainer; fg = onSecondaryContainer; break;
            case OUTLINED: fill = Color.TRANSPARENT; fg = primary; stroke = outline; break;
            default: fill = Color.TRANSPARENT; fg = primary; break;
        }
        b.setTextColor(fg);
        GradientDrawable bg = shape(fill, 20, stroke);
        GradientDrawable mask = shape(Color.WHITE, 20, 0);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf((fg & 0x00FFFFFF) | 0x33000000), bg, mask));
        b.setOnClickListener(l);
        return b;
    }

    /** Сегментированный переключатель из двух-трёх вариантов (вкладки). */
    LinearLayout segmented(String[] labels, int selected, java.util.function.IntConsumer onPick) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackground(shape(Color.TRANSPARENT, 20, outline));
        row.setPadding(dp(1), dp(1), dp(1), dp(1));
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView t = text((i == selected ? "✓  " : "") + labels[i], LABEL_L, true,
                    i == selected ? onSecondaryContainer : onSurface);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(dp(40));
            float r = dp(20);
            GradientDrawable g = new GradientDrawable();
            g.setColor(i == selected ? secondaryContainer : Color.TRANSPARENT);
            boolean first = i == 0, last = i == labels.length - 1;
            g.setCornerRadii(new float[]{first ? r : 0, first ? r : 0, last ? r : 0, last ? r : 0,
                    last ? r : 0, last ? r : 0, first ? r : 0, first ? r : 0});
            t.setBackground(g);
            t.setOnClickListener(v -> onPick.accept(idx));
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            if (!last) {
                View div = new View(c);
                div.setBackgroundColor(outline);
                row.addView(div, new LinearLayout.LayoutParams(dp(1), -1));
            }
        }
        return row;
    }

    // ---------- переключатель и ползунок в цветах темы ----------

    void style(Switch s) {
        int[][] st = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(st, new int[]{primary, outline}));
        s.setTrackTintList(new ColorStateList(st, new int[]{primaryContainer, containerHighest}));
        s.setTextColor(onSurface);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, BODY_L);
    }

    void style(SeekBar s) {
        s.setProgressTintList(ColorStateList.valueOf(primary));
        s.setThumbTintList(ColorStateList.valueOf(primary));
        s.setProgressBackgroundTintList(ColorStateList.valueOf(secondaryContainer));
    }

    View divider() {
        View v = new View(c);
        v.setBackgroundColor(outlineVariant);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(4);
        v.setLayoutParams(lp);
        return v;
    }

    static LinearLayout.LayoutParams wrap(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = topMargin;
        return lp;
    }

    static LinearLayout.LayoutParams full(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = topMargin;
        return lp;
    }
}
