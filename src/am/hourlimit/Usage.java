package am.hourlimit;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Считает время в приложениях по событиям UsageStats: скользящий час для групп и недельный журнал. */
final class Usage {
    static final long HOUR = 60L * 60 * 1000;
    static final long MIN = 60_000L;
    static final long DAY = 24 * HOUR;
    static final String GATE_CLASS = "am.hourlimit.GateActivity";

    /** Сырой разбор событий: что на экране сейчас и интервалы по каждому пакету. */
    static final class Raw {
        String foreground;
        final Map<String, List<long[]>> byPkg = new HashMap<>();
        final Map<String, List<Long>> openTimes = new HashMap<>();
    }

    static final class Result {
        long used;          // мс группы за последний час
        long remaining;     // мс до лимита группы (не меньше 0)
        long availableAt;   // когда снова будет хотя бы минута; 0 — уже есть
    }

    /**
     * Проходит события с from по to, собирает интервалы «на экране» для пакетов из pkgs
     * и моменты заходов (переход на пакет с другого приложения или после выключения экрана).
     */
    static Raw scan(UsageStatsManager usm, long from, long to, Set<String> pkgs) {
        UsageEvents events = usm.queryEvents(from, to);
        UsageEvents.Event e = new UsageEvents.Event();
        Raw raw = new Raw();
        String fg = null;
        String fgClass = null;   // какой экран (activity) пакета сейчас открыт
        long fgStart = 0;
        String lastPkg = null;
        while (events.hasNextEvent()) {
            events.getNextEvent(e);
            int type = e.getEventType();
            String pkg = e.getPackageName();
            long t = e.getTimeStamp();
            // Свой прозрачный экран (попап/блокировка) не считаем ни заходом, ни приложением на экране.
            if (GATE_CLASS.equals(e.getClassName())) continue;
            if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                if (fg != null && !fg.equals(pkg)) {
                    close(raw, pkgs, fg, fgStart, t);
                    fg = null;
                }
                fgClass = e.getClassName();
                if (fg == null) {
                    fg = pkg;
                    fgStart = t;
                    if (!pkg.equals(lastPkg) && pkgs.contains(pkg)) {
                        raw.openTimes.computeIfAbsent(pkg, k -> new ArrayList<>()).add(t);
                    }
                    lastPkg = pkg;
                }
            } else if (type == UsageEvents.Event.ACTIVITY_PAUSED) {
                // Уход засчитываем только по паузе именно открытого сейчас экрана.
                // ACTIVITY_STOPPED не учитываем: при переходе внутри приложения «остановка»
                // старого экрана приходит уже после открытия нового (в т.ч. того же класса).
                if (pkg.equals(fg) && (fgClass == null || fgClass.equals(e.getClassName()))) {
                    close(raw, pkgs, fg, fgStart, t);
                    fg = null;
                    fgClass = null;
                }
            } else if (type == UsageEvents.Event.SCREEN_NON_INTERACTIVE
                    || type == UsageEvents.Event.DEVICE_SHUTDOWN) {
                if (fg != null) close(raw, pkgs, fg, fgStart, t);
                fg = null;
                fgClass = null;
                lastPkg = null;
            }
        }
        if (fg != null) close(raw, pkgs, fg, fgStart, to);
        raw.foreground = fg;
        return raw;
    }

    /** Скользящий час для группы. excluded — интервалы, которые не засчитываются (время на попапе). */
    static Result forGroup(Raw raw, Set<String> pkgs, long limit, List<long[]> excluded, long now) {
        long ws = now - HOUR;
        List<long[]> iv = new ArrayList<>();
        for (String p : pkgs) {
            List<long[]> l = raw.byPkg.get(p);
            if (l == null) continue;
            for (long[] x : l) {
                long a = Math.max(x[0], ws), b = Math.min(x[1], now);
                if (b > a) iv.add(new long[]{a, b});
            }
        }
        iv.sort((x, y) -> Long.compare(x[0], y[0]));
        iv = subtract(iv, excluded);

        Result r = new Result();
        long used = 0;
        for (long[] x : iv) used += x[1] - x[0];
        r.used = used;
        r.remaining = Math.max(0, limit - used);
        if (r.remaining < MIN) {
            // Сколько должно «выпасть» из окна, чтобы снова осталась минута.
            long excess = used - (limit - MIN);
            for (long[] x : iv) {
                long len = x[1] - x[0];
                if (excess < len) {
                    r.availableAt = x[0] + excess + HOUR;
                    break;
                }
                excess -= len;
            }
        }
        return r;
    }

    /** Время по дням (индекс 0 — сегодня) из интервалов пакета. */
    static long[] perDay(List<long[]> intervals, long[] dayStarts) {
        long[] out = new long[dayStarts.length];
        if (intervals == null) return out;
        for (long[] x : intervals) {
            for (int d = 0; d < dayStarts.length; d++) {
                long ds = dayStarts[d], de = ds + DAY;
                long a = Math.max(x[0], ds), b = Math.min(x[1], de);
                if (b > a) out[d] += b - a;
            }
        }
        return out;
    }

    /** Начала последних n дней по местному времени: [0] — сегодня, [1] — вчера и т.д. */
    static long[] dayStarts(int n) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long[] out = new long[n];
        for (int i = 0; i < n; i++) {
            out[i] = c.getTimeInMillis();
            c.add(Calendar.DAY_OF_MONTH, -1);
        }
        return out;
    }

    static int dayIndex(long t, long[] dayStarts) {
        for (int i = 0; i < dayStarts.length; i++) if (t >= dayStarts[i]) return i;
        return -1;
    }

    /** Вычитает из интервалов исключённые интервалы. */
    static List<long[]> subtract(List<long[]> in, List<long[]> ex) {
        if (ex == null || ex.isEmpty()) return in;
        List<long[]> cur = in;
        for (long[] x : ex) {
            List<long[]> next = new ArrayList<>();
            for (long[] iv : cur) {
                if (x[1] <= iv[0] || x[0] >= iv[1]) { next.add(iv); continue; }
                if (x[0] > iv[0]) next.add(new long[]{iv[0], x[0]});
                if (x[1] < iv[1]) next.add(new long[]{x[1], iv[1]});
            }
            cur = next;
        }
        return cur;
    }

    private static void close(Raw raw, Set<String> pkgs, String pkg, long s, long e) {
        if (!pkgs.contains(pkg) || e <= s) return;
        raw.byPkg.computeIfAbsent(pkg, k -> new ArrayList<>()).add(new long[]{s, e});
    }

    private Usage() {}
}
