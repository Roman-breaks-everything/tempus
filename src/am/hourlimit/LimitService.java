package am.hourlimit;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Set;

public class LimitService extends Service {
    static final String TAG = "HourLimit";
    private static final String CH_STATUS = "status";
    private static final String CH_WARN = "warn";
    private static final int NOTIF_STATUS = 1;
    private static final int NOTIF_WARN = 2;
    private static final int NOTIF_GUARD = 3;
    private static final long FREEZE_GAP = 15_000;
    private long lastAllowCheck;
    private boolean allowWarned;
    private boolean lastScreenOn;
    private static final long TICK = 1000;
    private static final long SESSION_GRACE = 30_000;
    private static final int[] CHOICES = {1, 2, 5, 10, 15, 30};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private UsageStatsManager usm;
    private WindowManager wm;
    private NotificationManager nm;

    static LimitService instance;

    // Прозрачный экран (GateActivity): что показываем — null, "picker" или "blocked".
    private String overlayKind;
    private TextView overlayText;
    private GateActivity gate;
    private boolean gateShown;        // экран сейчас на переднем плане
    private long gateRequestedAt;
    private String pickLabel, pickGroup, blockHead, blockBody;
    private long pickRemaining;

    // Сессия.
    private long sessionBudget;     // мс, выбранные в попапе; 0 — сессии нет
    private long sessionUsed;       // мс, проведённые в ограниченных приложениях в этой сессии
    private long lastLimitedSeen;   // когда в последний раз видели ограниченное приложение на экране
    private long lastTick;
    private boolean warnedMinute;
    private String lastStatus = "";
    private String sentHomeFor;
    private long lastBeat;
    private String sessionGroup;
    private String sessionGroupPending;
    private String pickerPkg;
    private final java.util.Set<String> exhaustedGroups = new java.util.HashSet<>();
    private long blockedUntil;
    private long pickerShownAt;
    private final java.util.List<long[]> excluded = new java.util.ArrayList<>();
    private String homePkg;
    private static final long EMPTY = 5_000;
    private static final long BLOCK_HOLD = 15_000;
    private long lastRemaining = Long.MAX_VALUE;
    private final Usage.Day day = new Usage.Day();
    private String lastFg = "";

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            try {
                check();
            } catch (Throwable t) {
                FileLog.e("check failed", t);
            }
            // При выключенном экране проверки не нужны: открыть приложение нельзя. Продолжим по SCREEN_ON.
            android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
            if (pm != null && !pm.isInteractive()) {
                if (!paused) {
                    paused = true;
                    FileLog.w("paused: screen off");
                }
                return;
            }
            handler.postDelayed(this, TICK);
        }
    };

    private boolean paused;

    private final android.content.BroadcastReceiver screenReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_SCREEN_ON.equals(i.getAction()) || Intent.ACTION_USER_PRESENT.equals(i.getAction())) {
                if (paused) FileLog.w("resumed: " + i.getAction());
                paused = false;
                lastTick = System.currentTimeMillis(); // пауза — не провал заморозки
                handler.removeCallbacks(tick);
                handler.post(tick);
            }
        }
    };

    static void start(Context c) {
        c.startForegroundService(new Intent(c, LimitService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        FileLog.init(this);
        usm = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        nm = getSystemService(NotificationManager.class);
        createChannels();
        startForeground(NOTIF_STATUS, statusNotif(getString(R.string.status_starting)),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        lastTick = System.currentTimeMillis();
        syncKeepAlive();
        loadExcluded();
        android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screenReceiver, f);
        FileLog.w("service created, excluded intervals: " + excluded.size());
    }

    /** Каналы уведомлений; повторный вызов обновляет их названия после смены языка. */
    private void createChannels() {
        nm.createNotificationChannel(new NotificationChannel(
                CH_STATUS, getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(
                CH_WARN, getString(R.string.channel_warn), NotificationManager.IMPORTANCE_HIGH));
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        createChannels();
        lastStatus = ""; // перерисовать шторку на новом языке
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        handler.removeCallbacks(tick);
        handler.post(tick);
        return START_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        try { unregisterReceiver(screenReceiver); } catch (Throwable ignored) {}
        hideOverlay();
        if (keepAlive != null) {
            try { wm.removeView(keepAlive); } catch (Throwable ignored) {}
            keepAlive = null;
        }
        FileLog.w("service destroyed");
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    // Время на попапе выбора хранится в files/excluded.txt ("начало конец" в мс), чтобы пережить перезапуск.
    // Храним с полуночи (но не меньше 2 часов) — для часового и дневного лимита.
    private java.io.File excludedFile() {
        return excludedFile(this);
    }

    private static java.io.File excludedFile(Context c) {
        return new java.io.File(c.getFilesDir(), "excluded.txt");
    }

    static long excludedKeepFrom(long now) {
        return Math.min(now - 2 * Usage.HOUR, Usage.dayStarts(1)[0]);
    }

    /** Интервалы попапа из файла; читает и главный экран. */
    static java.util.List<long[]> readExcluded(Context c) {
        java.util.List<long[]> out = new java.util.ArrayList<>();
        long cutoff = excludedKeepFrom(System.currentTimeMillis());
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(excludedFile(c)))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.trim().split(" ");
                if (p.length != 2) continue;
                long a = Long.parseLong(p[0]), b = Long.parseLong(p[1]);
                if (b >= cutoff && b > a) out.add(new long[]{a, b});
            }
        } catch (java.io.FileNotFoundException ignored) {
        } catch (Exception e) {
            FileLog.e("load excluded failed", e);
        }
        return out;
    }

    private void loadExcluded() {
        excluded.clear();
        excluded.addAll(readExcluded(this));
    }

    private void saveExcluded() {
        try (java.io.FileWriter w = new java.io.FileWriter(excludedFile(), false)) {
            for (long[] x : excluded) w.write(x[0] + " " + x[1] + "\n");
        } catch (Exception e) {
            FileLog.e("save excluded failed", e);
        }
    }

    /** Невидимое окно 1x1: HyperOS не замораживает приложения с видимым окном. */
    private View keepAlive;

    /** Держит окно-страховку в соответствии с переключателем в настройках. */
    private void syncKeepAlive() {
        boolean want = Prefs.keepAliveWindow(this);
        if (want && keepAlive == null) addKeepAlive();
        if (!want && keepAlive != null) {
            try { wm.removeView(keepAlive); } catch (Throwable ignored) {}
            keepAlive = null;
            FileLog.w("keepalive window removed");
        }
    }

    /** Проверка защиты от заморозки: есть ли Tempus в списке HyperOS и не было ли провалов в работе. */
    private void checkFreezeGuard(long now, long gap) {
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        boolean screenOn = pm != null && pm.isInteractive();
        if (gap > FREEZE_GAP && screenOn && lastScreenOn && keepAlive == null) {
            FileLog.w("freeze gap detected: " + gap + " ms");
            warnGuard(getString(R.string.guard_gap_title), getString(R.string.guard_gap_body, (int) (gap / 1000)));
        }
        lastScreenOn = screenOn;
        if (now - lastAllowCheck < 60_000) return;
        lastAllowCheck = now;
        Boolean in = Prefs.inGameAllowlist(this);
        Prefs.setAllowlistState(this, in);
        if (Boolean.FALSE.equals(in) && keepAlive == null && !allowWarned) {
            allowWarned = true;
            FileLog.w("not in game allowlist");
            warnGuard(getString(R.string.guard_list_title), getString(R.string.guard_list_body));
        } else if (Boolean.TRUE.equals(in)) {
            allowWarned = false;
        }
    }

    private void warnGuard(String title, String text) {
        FileLog.w("guard: " + text);
        nm.notify(NOTIF_GUARD, new Notification.Builder(this, CH_WARN)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build());
    }

    private void addKeepAlive() {
        if (keepAlive != null || !Settings.canDrawOverlays(this)) return;
        View v = new View(this);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        try {
            wm.addView(v, p);
            keepAlive = v;
            FileLog.w("keepalive window added");
        } catch (Throwable t) {
            FileLog.e("keepalive add failed", t);
        }
    }

    private void check() {
        long now = System.currentTimeMillis();
        long gap = now - lastTick;
        long dt = Math.max(0, Math.min(gap, 5000));
        lastTick = now;
        syncKeepAlive();
        checkFreezeGuard(now, gap);

        java.util.List<Groups.Group> groups = new java.util.ArrayList<>();
        for (Groups.Group g : Groups.load(this)) if (g.enabled && !g.packages.isEmpty()) groups.add(g);
        java.util.Set<String> all = Groups.allPackages(groups);

        // Время на попапе выбора не засчитывается: закрытые интервалы + текущий, если попап открыт.
        long keepFrom = excludedKeepFrom(now);
        if (excluded.removeIf(x -> x[1] < keepFrom)) saveExcluded();
        java.util.List<long[]> ex = new java.util.ArrayList<>(excluded);
        if ("picker".equals(overlayKind) && pickerShownAt > 0) ex.add(new long[]{pickerShownAt, now});
        day.refresh(usm, now, all);
        Usage.Raw raw = Usage.scan(usm, day.scanFrom(now), now, all);
        String fg = raw.foreground;
        // Под попапом приложение на паузе и в событиях его нет — считаем, что человек всё ещё в нём.
        boolean fgReal = fg != null;
        if (fg == null && "picker".equals(overlayKind) && pickerPkg != null) fg = pickerPkg;
        // Приложение оказалось поверх нашего экрана (например, через недавние) — показать экран заново.
        boolean reopenGate = fgReal && overlayKind != null && !gateShown && now - gateRequestedAt > 2000;

        Groups.Group fgGroup = null;
        Usage.Result r = null;
        java.util.Map<String, Usage.Result> results = new java.util.LinkedHashMap<>();
        for (Groups.Group g : groups) {
            Usage.Result gr = Usage.forGroup(raw, g.packages, g.limitMs(), g.dailyLimitMs(), ex, now, day);
            results.put(g.id, gr);
            // «Снова можно» — когда в исчерпанной группе снова есть хотя бы минута.
            boolean exh = gr.remaining < EMPTY;
            if (exh) exhaustedGroups.add(g.id);
            else if (gr.remaining >= Usage.MIN && exhaustedGroups.remove(g.id)) {
                warn(getString(R.string.warn_again_title), getString(R.string.warn_again_body, g.name, fmtMin(gr.remaining)));
            }
            if (fg != null && g.packages.contains(fg)) {
                fgGroup = g;
                r = gr;
            }
        }
        boolean inLimited = fgGroup != null;

        // Сессия привязана к группе: сброс после ухода из группы дольше SESSION_GRACE или при входе в другую группу.
        if (inLimited) {
            if (sessionBudget > 0 && !fgGroup.id.equals(sessionGroup)) {
                FileLog.w("session reset: switched to group " + fgGroup.id);
                endSession();
            }
            lastLimitedSeen = now;
            if (sessionBudget > 0 && !"picker".equals(overlayKind)) sessionUsed += dt;
        } else if (sessionBudget > 0 && now - lastLimitedSeen > SESSION_GRACE) {
            FileLog.w("session reset after leaving");
            endSession();
        }

        updateStatus(groups, results, fgGroup);
        if (r != null) lastRemaining = r.remaining;
        if (now - lastBeat > 15_000 || !String.valueOf(fg).equals(lastFg)) {
            lastBeat = now;
            lastFg = String.valueOf(fg);
            FileLog.w("tick fg=" + fg + " group=" + (fgGroup == null ? "-" : fgGroup.id)
                    + (r == null ? "" : " used=" + fmtMin(r.used) + " rem=" + fmtMin(r.remaining))
                    + " session=" + fmtMin(sessionBudget) + "/" + fmtMin(sessionUsed) + " overlay=" + overlayKind);
        }

        if (!inLimited) {
            sentHomeFor = null;
            // Экран блокировки остаётся на рабочем столе, пока не нажмут «Понятно» (не дольше BLOCK_HOLD),
            // но сразу уходит, если человек открыл другое приложение.
            boolean holdBlocked = "blocked".equals(overlayKind) && now < blockedUntil
                    && (fg == null || fg.equals(homePackage()));
            if (!holdBlocked) hideOverlay();
            return;
        }

        String label = label(fg);
        if (r.remaining < EMPTY) {
            endSession();
            String again = fmtTime(r.availableAt);
            String title = getString(r.dayExhausted ? R.string.limit_day_title : R.string.limit_title);
            String body = r.dayExhausted ? getString(R.string.limit_day_body, fgGroup.name)
                    : getString(R.string.limit_body, fgGroup.name, again);
            if (!fg.equals(sentHomeFor)) {
                warn(title, r.dayExhausted ? getString(R.string.warn_limit_day_body, fgGroup.name)
                        : getString(R.string.warn_limit_body, fgGroup.name, again));
                Stats.add(this, fg, Stats.BLOCK);
            }
            // Сначала на рабочий стол, потом экран блокировки — чтобы он оказался поверх.
            sendHomeOnce(fg);
            showBlocked(title, body, reopenGate);
            return;
        }
        if (sessionBudget == 0) {
            pickerPkg = fg;
            showPicker(label, fgGroup.name, r.remaining, reopenGate);
            if ("picker".equals(overlayKind)) sessionGroupPending = fgGroup.id;
            return;
        }
        long sessionLeft = sessionBudget - sessionUsed;
        if (sessionLeft <= 0) {
            FileLog.w("session over in " + fg);
            String over = sessionOverText(label, sessionBudget);
            endSession();
            warn(getString(R.string.session_title), over);
            if (!fg.equals(sentHomeFor)) Stats.add(this, fg, Stats.BLOCK);
            sendHomeOnce(fg);
            showBlocked(getString(R.string.session_title), over, reopenGate);
            return;
        }
        hideOverlay();
        long left = Math.min(sessionLeft, r.remaining);
        if (!warnedMinute && left <= Usage.MIN) {
            warnedMinute = true;
            warn(getString(R.string.warn_minute_title), getString(R.string.warn_minute_body, label));
        }
    }

    private String homePackage() {
        if (homePkg == null) {
            Intent h = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(h, 0);
            homePkg = ri != null ? ri.activityInfo.packageName : "";
        }
        return homePkg;
    }

    private void endSession() {
        sessionGroup = null;
        sessionBudget = 0;
        sessionUsed = 0;
        warnedMinute = false;
    }

    private void startSession(int minutes) {
        startSessionMs(minutes * Usage.MIN);
    }

    private void startSessionMs(long budget) {
        sessionBudget = budget;
        sessionGroup = sessionGroupPending;
        sessionUsed = 0;
        // Для коротких сессий «осталась минута» бессмысленно — сразу помечаем как отправленное.
        warnedMinute = Math.min(sessionBudget, lastRemaining) <= 90_000;
        lastLimitedSeen = System.currentTimeMillis();
        FileLog.w("session started: " + fmtMin(budget));
        hideOverlay();
    }

    private void sendHomeOnce(String pkg) {
        if (pkg.equals(sentHomeFor)) return;
        sentHomeFor = pkg;
        goHome();
    }

    private void goHome() {
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(home);
        } catch (Throwable t) {
            FileLog.e("goHome failed", t);
        }
    }

    // ---------- прозрачный экран: попап и блокировка ----------

    /** Полноэкранная подложка-затемнение и по центру карточка-диалог в стиле M3 (скругление 28dp). */
    private LinearLayout[] dialogFrame(Context c, UI ui) {
        LinearLayout scrim = new LinearLayout(c);
        scrim.setGravity(Gravity.CENTER);
        scrim.setBackgroundColor(ui.dark ? 0xE6000000 : 0xCC000000);
        scrim.setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(24));
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ui.shape(ui.containerHigh, 28, 0));
        card.setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(20));
        scrim.addView(card, new LinearLayout.LayoutParams(-1, -2));
        return new LinearLayout[]{scrim, card};
    }

    private void showPicker(String label, String groupName, long remaining, boolean reopen) {
        if ("picker".equals(overlayKind)) {
            if (reopen) openGate();
            return;
        }
        hideOverlay();
        pickLabel = label;
        pickGroup = groupName;
        pickRemaining = remaining;
        overlayKind = "picker";
        pickerShownAt = System.currentTimeMillis();
        openGate();
    }

    private void showBlocked(String head, String body, boolean reopen) {
        if ("blocked".equals(overlayKind)) {
            blockBody = body;
            if (overlayText != null) overlayText.setText(body);
            if (reopen) openGate();
            return;
        }
        hideOverlay();
        blockedUntil = System.currentTimeMillis() + BLOCK_HOLD;
        blockHead = head;
        blockBody = body;
        overlayKind = "blocked";
        openGate();
    }

    private void openGate() {
        gateRequestedAt = System.currentTimeMillis();
        try {
            startActivity(new Intent(this, GateActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION));
            FileLog.w("gate opened: " + overlayKind);
        } catch (Throwable t) {
            FileLog.e("gate open failed", t);
        }
    }

    /** Строит содержимое экрана для GateActivity; null — показывать нечего. */
    View buildGate(GateActivity a) {
        if (overlayKind == null) return null;
        gate = a;
        UI ui = new UI(a);
        LinearLayout[] f = dialogFrame(a, ui);
        LinearLayout card = f[1];
        overlayText = null;
        if ("picker".equals(overlayKind)) {
            long remaining = pickRemaining;
            card.addView(ui.text(pickLabel, UI.HEADLINE_S, false, ui.onSurface));
            card.addView(ui.text(a.getString(R.string.picker_body, pickGroup, fmtMin(remaining)), UI.BODY_M, false, ui.onSurfaceVariant), UI.full(ui.dp(12)));
            int maxMin = (int) (remaining / Usage.MIN);
            LinearLayout row = null;
            int inRow = 0;
            for (int m : CHOICES) {
                if (m > maxMin) break;
                if (row == null || inRow == 3) {
                    row = new LinearLayout(a);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    card.addView(row, UI.full(ui.dp(inRow == 3 ? 8 : 20)));
                    inRow = 0;
                }
                final int min = m;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                if (inRow > 0) lp.leftMargin = ui.dp(8);
                row.addView(ui.button(a.getString(R.string.picker_min, m), UI.TONAL, v -> startSession(min)), lp);
                inRow++;
            }
            // «Весь остаток» — всегда, с точным временем на момент нажатия.
            card.addView(ui.button(a.getString(R.string.picker_all, fmtMin(remaining)), UI.FILLED,
                    v -> startSessionMs(lastRemaining)), UI.full(ui.dp(maxMin > 0 ? 12 : 20)));
            LinearLayout actions = new LinearLayout(a);
            actions.setGravity(Gravity.END);
            actions.addView(ui.button(a.getString(R.string.picker_skip), UI.TEXT, v -> decline()));
            card.addView(actions, UI.full(ui.dp(12)));
        } else {
            TextView icon = ui.text("⌛", 32, false, ui.primary);
            icon.setGravity(Gravity.CENTER);
            card.addView(icon, UI.full(0));
            TextView h = ui.text(blockHead, UI.HEADLINE_S, false, ui.onSurface);
            h.setGravity(Gravity.CENTER);
            card.addView(h, UI.full(ui.dp(12)));
            TextView t = ui.text(blockBody, UI.BODY_M, false, ui.onSurfaceVariant);
            t.setGravity(Gravity.CENTER);
            card.addView(t, UI.full(ui.dp(12)));
            overlayText = t;
            LinearLayout actions = new LinearLayout(a);
            actions.setGravity(Gravity.END);
            actions.addView(ui.button(a.getString(R.string.close), UI.TEXT, v -> dismissBlocked()));
            card.addView(actions, UI.full(ui.dp(20)));
        }
        return f[0];
    }

    private void decline() {
        if (pickerPkg != null) Stats.add(this, pickerPkg, Stats.DECLINE);
        hideOverlay();
        goHome();
    }

    private void dismissBlocked() {
        blockedUntil = 0;
        hideOverlay();
    }

    /** «Назад» на экране: на попапе — как «Не заходить», на блокировке — как «Понятно». */
    void gateBack() {
        if ("picker".equals(overlayKind)) decline();
        else if ("blocked".equals(overlayKind)) dismissBlocked();
        else if (gate != null) gate.finish();
    }

    void gateVisible(GateActivity a, boolean shown) {
        if (a.isFinishing()) return;
        if (gate == a || gate == null) {
            gate = a;
            gateShown = shown;
        }
    }

    void gateDestroyed(GateActivity a) {
        if (gate == a) {
            gate = null;
            gateShown = false;
            overlayText = null;
        }
    }

    private void hideOverlay() {
        if (overlayKind == null) return;
        if ("picker".equals(overlayKind) && pickerShownAt > 0) {
            excluded.add(new long[]{pickerShownAt, System.currentTimeMillis()});
            saveExcluded();
            pickerShownAt = 0;
        }
        FileLog.w("gate hidden: " + overlayKind);
        overlayKind = null;
        overlayText = null;
        if (gate != null) {
            GateActivity g = gate;
            gate = null;
            gateShown = false;
            g.finish();
        }
    }

    // ---------- уведомления ----------

    /** Строка одной группы для шторки. */
    private String groupLine(Groups.Group g, Usage.Result r) {
        String line = r.remaining < EMPTY
                ? (r.dayExhausted ? getString(R.string.status_closed_day, g.name)
                        : r.availableAt > 0 ? getString(R.string.status_closed, g.name, fmtTime(r.availableAt))
                        : getString(R.string.status_closed_plain, g.name))
                : getString(R.string.status_left, g.name, fmtMin(r.hourRemaining), fmtMin(g.limitMs()));
        if (r.remaining >= EMPTY && g.dailyMinutes > 0) {
            line += getString(R.string.status_day, fmtMin(r.dayRemaining));
        }
        if (sessionBudget > 0 && g.id.equals(sessionGroup)) {
            line += getString(R.string.status_session, fmtMin(Math.max(0, sessionBudget - sessionUsed)));
        }
        return line;
    }

    private void updateStatus(java.util.List<Groups.Group> groups, java.util.Map<String, Usage.Result> results,
                              Groups.Group fgGroup) {
        String main;
        StringBuilder all = new StringBuilder();
        if (groups.isEmpty()) {
            main = getString(R.string.status_none);
            all.append(main);
        } else {
            // В свёрнутом уведомлении — группа открытого приложения (или с активной сессией), иначе первая.
            Groups.Group head = fgGroup;
            if (head == null && sessionGroup != null) {
                for (Groups.Group g : groups) if (g.id.equals(sessionGroup)) head = g;
            }
            if (head == null) head = groups.get(0);
            main = groupLine(head, results.get(head.id));
            all.append(main);
            for (Groups.Group g : groups) {
                if (g == head) continue;
                all.append('\n').append(groupLine(g, results.get(g.id)));
            }
        }
        String key = main + "|" + all;
        if (key.equals(lastStatus)) return;
        lastStatus = key;
        String title = "Tempus";
        nm.notify(NOTIF_STATUS, statusNotif(title, main, all.toString()));
    }

    private Notification statusNotif(String text) {
        return statusNotif("Tempus", text, text);
    }

    private Notification statusNotif(String title, String text, String big) {
        return new Notification.Builder(this, CH_STATUS)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(big))
                .setContentIntent(openApp())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private void warn(String title, String text) {
        FileLog.w("warn: " + title + " / " + text);
        nm.notify(NOTIF_WARN, new Notification.Builder(this, CH_WARN)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build());
    }

    private PendingIntent openApp() {
        return PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
    }

    // ---------- утилиты ----------

    /** «Выбранные 5 минут в Instagram истекли»; для неровного времени («весь остаток») — с точным временем. */
    private String sessionOverText(String label, long budget) {
        if (budget % Usage.MIN == 0) {
            int m = (int) (budget / Usage.MIN);
            return getResources().getQuantityString(R.plurals.session_body, m, m, label);
        }
        return getString(R.string.session_body_time, label, fmtMin(budget));
    }

    private String label(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    private static boolean contains(int[] a, int v) {
        for (int x : a) if (x == v) return true;
        return false;
    }

    /** 4:12, а от часа — 1:05:00. */
    static String fmtMin(long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s >= 3600) return String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    static String fmtTime(long t) {
        return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(t));
    }
}
