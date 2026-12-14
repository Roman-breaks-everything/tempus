package am.hourlimit;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.usage.UsageStatsManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private UI ui;
    private TextView status;
    private Button usageBtn;
    private Button overlayBtn;
    private LinearLayout tabsHolder;
    private LinearLayout content;
    private boolean journalTab;
    private TextView guardState;
    private Map<String, String> labels;   // пакет → название, все запускаемые приложения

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

        TextView title = ui.text("Tempus", UI.HEADLINE_M, false, ui.onSurface);
        title.setPadding(ui.dp(4), 0, 0, 0);
        root.addView(title);
        status = ui.text("", UI.BODY_M, false, ui.onSurfaceVariant);
        status.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), 0);
        root.addView(status);

        usageBtn = ui.button("Выдать доступ к истории использования", UI.FILLED,
                v -> startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
        root.addView(usageBtn, UI.full(ui.dp(12)));
        overlayBtn = ui.button("Выдать показ поверх окон", UI.FILLED, v -> startActivity(new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        root.addView(overlayBtn, UI.full(ui.dp(8)));

        tabsHolder = new LinearLayout(this);
        root.addView(tabsHolder, UI.full(ui.dp(20)));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content);

        // Защита от заморозки HyperOS.
        root.addView(section("Защита от заморозки"));
        LinearLayout guardCard = ui.card();
        guardState = ui.text("", UI.BODY_M, false, ui.onSurfaceVariant);
        guardCard.addView(guardState);
        Switch guard = new Switch(this);
        guard.setText("Окно-страховка 1×1");
        ui.style(guard);
        guard.setChecked(Prefs.keepAliveWindow(this));
        guard.setOnCheckedChangeListener((v, c) -> Prefs.setKeepAliveWindow(this, c));
        guardCard.addView(guard, UI.full(ui.dp(8)));
        guardCard.addView(ui.text("Включай, если Tempus убрали из списка HyperOS. Android будет показывать уведомление «поверх других окон».",
                UI.BODY_S, false, ui.onSurfaceVariant));
        root.addView(guardCard);

        TextView credits = ui.text("Иконка: «Hourglass» (Lorc) и «Death Skull» (sbed), game-icons.net, CC BY 3.0.",
                UI.BODY_S, false, ui.onSurfaceVariant);
        credits.setPadding(ui.dp(4), ui.dp(24), ui.dp(4), 0);
        root.addView(credits);

        setContentView(scroll);
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        labels = loadLabels();
    }

    @Override protected void onResume() {
        super.onResume();
        boolean usageOk = hasUsageAccess();
        boolean overlayOk = Settings.canDrawOverlays(this);
        usageBtn.setVisibility(usageOk ? View.GONE : View.VISIBLE);
        overlayBtn.setVisibility(overlayOk ? View.GONE : View.VISIBLE);
        if (usageOk && overlayOk) {
            LimitService.start(this);
            status.setText("Сторож работает. При входе в приложение из группы спросит, на сколько заходишь.");
        } else {
            status.setText("Не хватает разрешений — выдай их кнопками ниже.");
        }
        String st = Prefs.allowlistState(this);
        guardState.setText("yes".equals(st) ? "Tempus в списке HyperOS — страховка не нужна."
                : "no".equals(st) ? "Tempus НЕ в списке HyperOS — включи страховку или добавь его снова."
                : "Список HyperOS ещё не проверен.");
        render();
    }

    private void render() {
        tabsHolder.removeAllViews();
        tabsHolder.addView(ui.segmented(new String[]{"Группы", "Журнал"}, journalTab ? 1 : 0, i -> {
            journalTab = i == 1;
            render();
        }), new LinearLayout.LayoutParams(-1, -2));
        content.removeAllViews();
        if (journalTab) renderJournal(); else renderGroups();
    }

    private TextView section(String s) {
        TextView t = ui.text(s, UI.TITLE_S, true, ui.primary);
        t.setPadding(ui.dp(4), ui.dp(28), 0, ui.dp(0));
        return t;
    }

    // ---------- Группы ----------

    private void renderGroups() {
        List<Groups.Group> groups = Groups.load(this);
        for (Groups.Group g : groups) content.addView(groupCard(g));
        Button add = ui.button("+  Добавить группу", UI.TONAL, v -> {
            List<Groups.Group> gs = Groups.load(this);
            Groups.Group g = new Groups.Group();
            g.id = Groups.newId(gs);
            g.name = "Группа " + (gs.size() + 1);
            g.minutes = 10;
            gs.add(g);
            Groups.save(this, gs);
            render();
        });
        content.addView(add, UI.wrap(ui.dp(16)));
    }

    private View groupCard(Groups.Group g) {
        LinearLayout card = ui.card();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(ui.text(g.name, UI.TITLE_L, false, ui.onSurface), new LinearLayout.LayoutParams(0, -2, 1));
        Switch on = new Switch(this);
        ui.style(on);
        on.setChecked(g.enabled);
        on.setOnCheckedChangeListener((v, c) -> update(g.id, x -> x.enabled = c));
        head.addView(on);
        card.addView(head);

        TextView min = ui.text("", UI.BODY_L, false, ui.onSurface);
        setMinutesText(min, g.minutes);
        card.addView(min, UI.full(ui.dp(8)));
        SeekBar seek = new SeekBar(this);
        ui.style(seek);
        seek.setMax(59);
        seek.setProgress(g.minutes - 1);
        seek.setPadding(ui.dp(4), ui.dp(12), ui.dp(4), ui.dp(12));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { setMinutesText(min, p + 1); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {
                int m = s.getProgress() + 1;
                update(g.id, x -> x.minutes = m);
            }
        });
        card.addView(seek);

        StringBuilder apps = new StringBuilder();
        for (String p : g.packages) {
            if (apps.length() > 0) apps.append(" · ");
            apps.append(label(p));
        }
        card.addView(ui.text(apps.length() == 0 ? "Приложений нет" : apps.toString(), UI.BODY_M, false, ui.onSurfaceVariant));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        row.addView(ui.button("Приложения", UI.TEXT, v -> pickApps(g.id)));
        row.addView(ui.button("Название", UI.TEXT, v -> rename(g.id, g.name)));
        Button del = ui.button("Удалить", UI.TEXT, v -> new AlertDialog.Builder(this)
                .setTitle("Удалить группу?")
                .setMessage("«" + g.name + "» и её лимит будут удалены.")
                .setPositiveButton("Удалить", (d, w) -> {
                    List<Groups.Group> gs = Groups.load(this);
                    gs.removeIf(x -> x.id.equals(g.id));
                    Groups.save(this, gs);
                    render();
                })
                .setNegativeButton("Отмена", null)
                .show());
        del.setTextColor(ui.error);
        row.addView(del);
        card.addView(row, UI.full(ui.dp(8)));
        return card;
    }

    private void setMinutesText(TextView t, int m) {
        t.setText(m + " мин в скользящий час");
    }

    private interface Edit { void apply(Groups.Group g); }

    private void update(String id, Edit e) {
        List<Groups.Group> gs = Groups.load(this);
        for (Groups.Group g : gs) if (g.id.equals(id)) e.apply(g);
        Groups.save(this, gs);
    }

    private void rename(String id, String current) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setText(current);
        input.setSelection(current.length());
        LinearLayout box = new LinearLayout(this);
        box.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0);
        box.addView(input, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this)
                .setTitle("Название группы")
                .setView(box)
                .setPositiveButton("Сохранить", (d, w) -> {
                    String n = input.getText().toString().trim();
                    if (!n.isEmpty()) update(id, g -> g.name = n);
                    render();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    /** Выбор приложений: приложения из других групп помечены и при выборе переезжают сюда. */
    private void pickApps(String id) {
        List<Groups.Group> gs = Groups.load(this);
        Map<String, String> owner = new HashMap<>();
        Set<String> mine = null;
        for (Groups.Group g : gs) {
            if (g.id.equals(id)) mine = g.packages;
            else for (String p : g.packages) owner.put(p, g.name);
        }
        if (mine == null) return;
        final Set<String> selected = mine;
        List<String> pkgs = new ArrayList<>(labels.keySet());
        pkgs.sort((a, b) -> {
            boolean sa = selected.contains(a), sb = selected.contains(b);
            if (sa != sb) return sa ? -1 : 1;
            return labels.get(a).compareToIgnoreCase(labels.get(b));
        });
        String[] names = new String[pkgs.size()];
        boolean[] checked = new boolean[pkgs.size()];
        for (int i = 0; i < pkgs.size(); i++) {
            String p = pkgs.get(i);
            names[i] = labels.get(p) + (owner.containsKey(p) ? "  · в «" + owner.get(p) + "»" : "");
            checked[i] = selected.contains(p);
        }
        new AlertDialog.Builder(this)
                .setTitle("Приложения группы")
                .setMultiChoiceItems(names, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Готово", (d, w) -> {
                    List<Groups.Group> all = Groups.load(this);
                    for (Groups.Group g : all) {
                        for (int i = 0; i < pkgs.size(); i++) {
                            String p = pkgs.get(i);
                            if (g.id.equals(id)) {
                                if (checked[i]) g.packages.add(p); else g.packages.remove(p);
                            } else if (checked[i]) {
                                g.packages.remove(p); // одно приложение — только в одной группе
                            }
                        }
                    }
                    Groups.save(this, all);
                    render();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ---------- Журнал ----------

    private void renderJournal() {
        if (!hasUsageAccess()) {
            content.addView(ui.text("Нет доступа к истории использования.", UI.BODY_M, false, ui.onSurfaceVariant));
            return;
        }
        TextView loading = ui.text("Считаю…", UI.BODY_M, false, ui.onSurfaceVariant);
        loading.setPadding(ui.dp(4), ui.dp(16), 0, 0);
        content.addView(loading);
        new Thread(() -> {
            List<Groups.Group> gs = Groups.load(this);
            long[] days = Usage.dayStarts(7);
            long now = System.currentTimeMillis();
            Set<String> all = Groups.allPackages(gs);
            UsageStatsManager usm = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
            Usage.Raw raw = Usage.scan(usm, days[6], now, all);
            List<Stats.Event> evs = Stats.read(this, days[6]);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (!journalTab) return;
                content.removeAllViews();
                SimpleDateFormat df = new SimpleDateFormat("EE, d MMM", new Locale("ru"));
                for (Groups.Group g : gs) {
                    content.addView(section(g.name + " · " + g.minutes + " мин/час"));
                    if (g.packages.isEmpty()) {
                        content.addView(ui.text("Приложений нет", UI.BODY_M, false, ui.onSurfaceVariant));
                    }
                    for (String p : g.packages) content.addView(appTable(p, raw, evs, days, df));
                }
                TextView note = ui.text("Заходы — сколько раз открывал приложение. Блоки — сколько раз Tempus выкинул. "
                        + "Отказы — сколько раз нажал «Не заходить». Блоки и отказы считаются с версии 3.2.",
                        UI.BODY_S, false, ui.onSurfaceVariant);
                note.setPadding(ui.dp(4), ui.dp(16), ui.dp(4), 0);
                content.addView(note);
            });
        }).start();
    }

    private View appTable(String pkg, Usage.Raw raw, List<Stats.Event> evs, long[] days, SimpleDateFormat df) {
        LinearLayout card = ui.card();
        long[] time = Usage.perDay(raw.byPkg.get(pkg), days);
        int[] opens = new int[days.length], blocks = new int[days.length], declines = new int[days.length];
        List<Long> ot = raw.openTimes.get(pkg);
        if (ot != null) for (long t : ot) { int d = Usage.dayIndex(t, days); if (d >= 0) opens[d]++; }
        for (Stats.Event e : evs) {
            if (!e.pkg.equals(pkg)) continue;
            int d = Usage.dayIndex(e.time, days);
            if (d < 0) continue;
            if (Stats.BLOCK.equals(e.type)) blocks[d]++;
            else if (Stats.DECLINE.equals(e.type)) declines[d]++;
        }
        long tt = 0; int to = 0, tb = 0, td = 0;
        for (int i = 0; i < days.length; i++) { tt += time[i]; to += opens[i]; tb += blocks[i]; td += declines[i]; }

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.BOTTOM);
        head.addView(ui.text(label(pkg), UI.TITLE_L, false, ui.onSurface), new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(ui.text(fmtDur(tt) + " за неделю", UI.TITLE_S, true, ui.primary));
        card.addView(head);

        LinearLayout hdr = row("", "Время", "Заходы", "Блоки", "Отказы", UI.LABEL_L, true, ui.onSurfaceVariant);
        hdr.setPadding(0, ui.dp(12), 0, ui.dp(4));
        card.addView(hdr);
        card.addView(ui.divider());
        for (int i = 0; i < days.length; i++) {
            String day = i == 0 ? "Сегодня" : i == 1 ? "Вчера" : df.format(new Date(days[i]));
            card.addView(row(day, fmtDur(time[i]), num(opens[i]), num(blocks[i]), num(declines[i]),
                    UI.BODY_M, false, i == 0 ? ui.onSurface : ui.onSurfaceVariant));
        }
        card.addView(ui.divider());
        card.addView(row("Итого", fmtDur(tt), num(to), num(tb), num(td), UI.BODY_M, true, ui.onSurface));
        return card;
    }

    private static String num(int n) {
        return n == 0 ? "—" : String.valueOf(n);
    }

    private LinearLayout row(String a, String b, String c, String d, String e, int sp, boolean medium, int color) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, ui.dp(5), 0, ui.dp(5));
        float[] w = {1.7f, 1.3f, 1f, 1f, 1f};
        String[] v = {a, b, c, d, e};
        for (int i = 0; i < 5; i++) {
            TextView t = ui.text(v[i], sp, medium, color);
            t.setGravity(i == 0 ? Gravity.START : Gravity.END);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, w[i]));
        }
        return r;
    }

    // ---------- утилиты ----------

    private Map<String, String> loadLabels() {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, String> m = new HashMap<>();
        for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (!pkg.equals(getPackageName())) m.put(pkg, ri.loadLabel(pm).toString());
        }
        return m;
    }

    private String label(String pkg) {
        String l = labels == null ? null : labels.get(pkg);
        return l != null ? l : pkg;
    }

    private static String fmtDur(long ms) {
        long m = ms / 60_000;
        if (m >= 60) return String.format(Locale.US, "%d ч %02d мин", m / 60, m % 60);
        return m + " мин";
    }

    private boolean hasUsageAccess() {
        AppOpsManager ops = getSystemService(AppOpsManager.class);
        int mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }
}
