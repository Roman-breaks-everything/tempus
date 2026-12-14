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

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = ui.text("Tempus", UI.HEADLINE_M, false, ui.onSurface);
        title.setPadding(ui.dp(4), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(ui.button(getString(R.string.settings), UI.TEXT,
                v -> startActivity(new Intent(this, SettingsActivity.class))));
        root.addView(header);
        status = ui.text("", UI.BODY_M, false, ui.onSurfaceVariant);
        status.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), 0);
        root.addView(status);

        usageBtn = ui.button(getString(R.string.perm_usage), UI.FILLED,
                v -> startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));
        root.addView(usageBtn, UI.full(ui.dp(12)));
        overlayBtn = ui.button(getString(R.string.perm_overlay), UI.FILLED, v -> startActivity(new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        root.addView(overlayBtn, UI.full(ui.dp(8)));

        tabsHolder = new LinearLayout(this);
        root.addView(tabsHolder, UI.full(ui.dp(20)));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content);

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
            status.setText(R.string.main_running);
        } else {
            status.setText(R.string.main_no_perms);
        }
        render();
    }

    private void render() {
        tabsHolder.removeAllViews();
        tabsHolder.addView(ui.segmented(new String[]{getString(R.string.tab_groups), getString(R.string.tab_stats)}, journalTab ? 1 : 0, i -> {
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
        Map<String, Usage.Result> res = groupUsage(groups);
        for (Groups.Group g : groups) content.addView(groupCard(g, res.get(g.id)));
        Button add = ui.button(getString(R.string.group_add), UI.TONAL, v -> {
            List<Groups.Group> gs = Groups.load(this);
            Groups.Group g = new Groups.Group();
            g.id = Groups.newId(gs);
            g.name = getString(R.string.new_group, gs.size() + 1);
            g.minutes = 10;
            gs.add(g);
            Groups.save(this, gs);
            render();
        });
        content.addView(add, UI.wrap(ui.dp(16)));
    }

    /** Остатки по группам на сейчас: час и день. Пусто, если нет доступа к истории использования. */
    private Map<String, Usage.Result> groupUsage(List<Groups.Group> groups) {
        Map<String, Usage.Result> out = new HashMap<>();
        if (!hasUsageAccess()) return out;
        long now = System.currentTimeMillis();
        UsageStatsManager usm = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
        Usage.Raw raw = Usage.scan(usm, Math.min(Usage.dayStarts(1)[0], now - 2 * Usage.HOUR), now,
                Groups.allPackages(groups));
        List<long[]> ex = LimitService.readExcluded(this);
        for (Groups.Group g : groups) {
            out.put(g.id, Usage.forGroup(raw, g.packages, g.limitMs(), g.dailyLimitMs(), ex, now, null));
        }
        return out;
    }

    private View groupCard(Groups.Group g, Usage.Result r) {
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
                render();
            }
        });
        card.addView(seek);

        // Дневной лимит: шаг 15 минут, до 8 часов.
        Switch daily = new Switch(this);
        daily.setText(getString(R.string.daily_switch));
        ui.style(daily);
        daily.setChecked(g.dailyMinutes > 0);
        card.addView(daily, UI.full(ui.dp(4)));
        TextView dayText = ui.text("", UI.BODY_L, false, ui.onSurface);
        SeekBar daySeek = new SeekBar(this);
        ui.style(daySeek);
        daySeek.setMax(31);
        int dm = g.dailyMinutes > 0 ? g.dailyMinutes : 60;
        daySeek.setProgress(Math.max(0, Math.min(31, dm / 15 - 1)));
        daySeek.setPadding(ui.dp(4), ui.dp(12), ui.dp(4), ui.dp(12));
        dayText.setText(getString(R.string.daily_amount, fmtDur(dm * Usage.MIN)));
        daySeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                dayText.setText(getString(R.string.daily_amount, fmtDur((p + 1) * 15 * Usage.MIN)));
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {
                int m = (s.getProgress() + 1) * 15;
                update(g.id, x -> x.dailyMinutes = m);
                render();
            }
        });
        dayText.setVisibility(g.dailyMinutes > 0 ? View.VISIBLE : View.GONE);
        daySeek.setVisibility(g.dailyMinutes > 0 ? View.VISIBLE : View.GONE);
        daily.setOnCheckedChangeListener((v, c) -> {
            int m = c ? (daySeek.getProgress() + 1) * 15 : 0;
            update(g.id, x -> x.dailyMinutes = m);
            render();
        });
        card.addView(dayText, UI.full(ui.dp(4)));
        card.addView(daySeek);

        // Сколько осталось сейчас.
        if (r != null) {
            card.addView(ui.text(getString(R.string.group_left_hour, LimitService.fmtMin(r.hourRemaining),
                    LimitService.fmtMin(g.limitMs())), UI.BODY_M, false, ui.onSurface), UI.full(ui.dp(4)));
            if (g.dailyMinutes > 0) {
                card.addView(ui.text(getString(R.string.group_left_day, LimitService.fmtMin(r.dayRemaining),
                        LimitService.fmtMin(g.dailyLimitMs())), UI.BODY_M, false, ui.onSurface), UI.full(ui.dp(2)));
            }
        }

        StringBuilder apps = new StringBuilder();
        for (String p : g.packages) {
            if (apps.length() > 0) apps.append(" · ");
            apps.append(label(p));
        }
        card.addView(ui.text(apps.length() == 0 ? getString(R.string.group_no_apps) : apps.toString(), UI.BODY_M, false, ui.onSurfaceVariant));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        row.addView(ui.button(getString(R.string.group_apps), UI.TEXT, v -> pickApps(g.id)));
        row.addView(ui.button(getString(R.string.group_rename), UI.TEXT, v -> rename(g.id, g.name)));
        Button del = ui.button(getString(R.string.group_delete), UI.TEXT, v -> new AlertDialog.Builder(this)
                .setTitle(getString(R.string.group_delete_title, g.name))
                .setMessage(R.string.group_delete_body)
                .setPositiveButton(R.string.group_delete, (d, w) -> {
                    List<Groups.Group> gs = Groups.load(this);
                    gs.removeIf(x -> x.id.equals(g.id));
                    Groups.save(this, gs);
                    render();
                })
                .setNegativeButton(R.string.cancel, null)
                .show());
        del.setTextColor(ui.error);
        row.addView(del);
        card.addView(row, UI.full(ui.dp(8)));
        return card;
    }

    private void setMinutesText(TextView t, int m) {
        t.setText(getString(R.string.group_minutes, m));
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
                .setTitle(R.string.group_name)
                .setView(box)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String n = input.getText().toString().trim();
                    if (!n.isEmpty()) update(id, g -> g.name = n);
                    render();
                })
                .setNegativeButton(R.string.cancel, null)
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
            names[i] = owner.containsKey(p) ? getString(R.string.pick_in_group, labels.get(p), owner.get(p)) : labels.get(p);
            checked[i] = selected.contains(p);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.pick_apps)
                .setMultiChoiceItems(names, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(R.string.done, (d, w) -> {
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
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---------- Журнал ----------

    private void renderJournal() {
        if (!hasUsageAccess()) {
            content.addView(ui.text(getString(R.string.stats_no_access), UI.BODY_M, false, ui.onSurfaceVariant));
            return;
        }
        TextView loading = ui.text(getString(R.string.loading), UI.BODY_M, false, ui.onSurfaceVariant);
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
                SimpleDateFormat df = new SimpleDateFormat("EE, d MMM", getResources().getConfiguration().getLocales().get(0));
                for (Groups.Group g : gs) {
                    content.addView(section(getString(R.string.stats_group, g.name, g.minutes)));
                    if (g.packages.isEmpty()) {
                        content.addView(ui.text(getString(R.string.group_no_apps), UI.BODY_M, false, ui.onSurfaceVariant));
                    }
                    for (String p : g.packages) content.addView(appTable(p, raw, evs, days, df));
                }
                TextView note = ui.text(getString(R.string.stats_note),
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
        head.addView(ui.text(getString(R.string.stats_week, fmtDur(tt)), UI.TITLE_S, true, ui.primary));
        card.addView(head);

        LinearLayout hdr = row("", getString(R.string.col_time), getString(R.string.col_opens), getString(R.string.col_blocks), getString(R.string.col_skips), UI.LABEL_L, true, ui.onSurfaceVariant);
        hdr.setPadding(0, ui.dp(12), 0, ui.dp(4));
        card.addView(hdr);
        card.addView(ui.divider());
        for (int i = 0; i < days.length; i++) {
            String day = i == 0 ? getString(R.string.today) : i == 1 ? getString(R.string.yesterday) : df.format(new Date(days[i]));
            card.addView(row(day, fmtDur(time[i]), num(opens[i]), num(blocks[i]), num(declines[i]),
                    UI.BODY_M, false, i == 0 ? ui.onSurface : ui.onSurfaceVariant));
        }
        card.addView(ui.divider());
        card.addView(row(getString(R.string.total), fmtDur(tt), num(to), num(tb), num(td), UI.BODY_M, true, ui.onSurface));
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

    private String fmtDur(long ms) {
        long m = ms / 60_000;
        if (m >= 60) return getString(R.string.dur_hm, (int) (m / 60), (int) (m % 60));
        return getString(R.string.dur_m, (int) m);
    }

    private boolean hasUsageAccess() {
        AppOpsManager ops = getSystemService(AppOpsManager.class);
        int mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }
}
