package am.hourlimit;

import android.app.Activity;
import android.app.LocaleManager;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** Настройки: язык, защита от заморозки, о приложении. */
public class SettingsActivity extends Activity {
    private static final String[] LANG_TAGS = {"", "en", "ru"};

    private UI ui;
    private TextView guardState;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        ui = new UI(this);
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().getDecorView().setBackgroundColor(ui.surface);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ui.surface);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root);
        scroll.setOnApplyWindowInsetsListener((v, ins) -> {
            Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            root.setPadding(ui.dp(16) + i.left, i.top + ui.dp(24), ui.dp(16) + i.right, i.bottom + ui.dp(24));
            return WindowInsets.CONSUMED;
        });

        TextView title = ui.text(getString(R.string.settings), UI.HEADLINE_M, false, ui.onSurface);
        title.setPadding(ui.dp(4), 0, 0, 0);
        root.addView(title);

        // Язык.
        if (Build.VERSION.SDK_INT >= 33) {
            root.addView(section(getString(R.string.language)));
            String[] names = {getString(R.string.language_system), "English", "Русский"};
            root.addView(ui.segmented(names, currentLang(), i -> setLang(LANG_TAGS[i])), UI.full(ui.dp(12)));
        }

        // Защита от заморозки.
        root.addView(section(getString(R.string.guard)));
        LinearLayout guardCard = ui.card();
        guardState = ui.text("", UI.BODY_M, false, ui.onSurfaceVariant);
        guardCard.addView(guardState);
        Switch guard = new Switch(this);
        guard.setText(getString(R.string.guard_switch));
        ui.style(guard);
        guard.setChecked(Prefs.keepAliveWindow(this));
        guard.setOnCheckedChangeListener((v, c) -> Prefs.setKeepAliveWindow(this, c));
        guardCard.addView(guard, UI.full(ui.dp(8)));
        guardCard.addView(ui.text(getString(R.string.guard_hint), UI.BODY_S, false, ui.onSurfaceVariant),
                UI.full(ui.dp(4)));
        root.addView(guardCard);

        // О приложении.
        root.addView(section(getString(R.string.about)));
        LinearLayout about = ui.card();
        about.addView(ui.text(getString(R.string.about_rolling), UI.BODY_M, false, ui.onSurface));
        about.addView(ui.text(getString(R.string.about_icon), UI.BODY_S, false, ui.onSurfaceVariant),
                UI.full(ui.dp(12)));
        String ver = "";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {}
        about.addView(ui.text(getString(R.string.version, ver), UI.BODY_S, false, ui.onSurfaceVariant),
                UI.full(ui.dp(8)));
        root.addView(about);

        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        String st = Prefs.allowlistState(this);
        guardState.setText(getString("yes".equals(st) ? R.string.guard_yes
                : "no".equals(st) ? R.string.guard_no : R.string.guard_unknown));
    }

    private TextView section(String s) {
        TextView t = ui.text(s, UI.TITLE_S, true, ui.primary);
        t.setPadding(ui.dp(4), ui.dp(28), 0, 0);
        return t;
    }

    private int currentLang() {
        LocaleList l = getSystemService(LocaleManager.class).getApplicationLocales();
        if (l.isEmpty()) return 0;
        String lang = l.get(0).getLanguage();
        for (int i = 1; i < LANG_TAGS.length; i++) if (LANG_TAGS[i].equals(lang)) return i;
        return 0;
    }

    /** Язык приложения; пустой тег — как в системе. Android сам пересоздаёт открытые экраны. */
    private void setLang(String tag) {
        getSystemService(LocaleManager.class).setApplicationLocales(
                tag.isEmpty() ? LocaleList.getEmptyLocaleList() : LocaleList.forLanguageTags(tag));
    }
}
