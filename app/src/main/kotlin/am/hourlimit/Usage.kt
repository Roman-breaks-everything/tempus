package am.hourlimit

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import java.util.Calendar

/** Считает время в приложениях по событиям UsageStats: скользящий час, день и статистика. */
object Usage {
    const val HOUR = 60L * 60 * 1000
    const val MIN = 60_000L
    const val DAY = 24 * HOUR
    const val GATE_CLASS = "am.hourlimit.GateActivity"

    /** Сырой разбор событий: что на экране сейчас и интервалы по каждому пакету. */
    class Raw {
        var foreground: String? = null
        val byPkg = HashMap<String, MutableList<LongArray>>()
        val openTimes = HashMap<String, MutableList<Long>>()
    }

    class Result {
        var used = 0L                       // мс группы за последний час
        var remaining = 0L                  // мс до ближайшего лимита: часового или дневного
        var availableAt = 0L                // когда снова будет хотя бы минута; 0 — уже есть
        var hourRemaining = 0L              // мс до часового лимита
        var dayUsed = 0L                    // мс группы с полуночи
        var dayRemaining = Long.MAX_VALUE   // мс до дневного лимита; MAX — дневного лимита нет
        var dayExhausted = false            // упёрлись в дневной лимит
        var returnAmount = 0L               // сколько вернётся в часовой лимит ближе всего (самый старый заход в окне)
        var returnAt = 0L                   // когда этот заход целиком выйдет из окна; 0 — возвращать нечего
    }

    /**
     * Дневной учёт. Время с полуночи до cutoff считается редко (раз в 10 минут) и хранится здесь,
     * свежая часть после cutoff берётся из ежесекундного прохода.
     */
    class Day {
        var dayStart = 0L
        var cutoff = 0L
        private var computedAt = 0L
        private var pkgsKey = ""
        var before = Raw()

        /** Пересчитать кэш, если сменились сутки, набор приложений или прошло 10 минут. */
        fun refresh(usm: UsageStatsManager, now: Long, pkgs: Set<String>) {
            val ds = dayStarts(1)[0]
            val key = pkgs.toString()
            if (ds == dayStart && key == pkgsKey && now - computedAt < 10 * MIN) return
            dayStart = ds
            pkgsKey = key
            computedAt = now
            cutoff = maxOf(ds, now - 2 * HOUR)
            before = if (cutoff > ds) scan(usm, ds, cutoff, pkgs) else Raw()
        }

        /** С какого момента делать ежесекундный проход: не позже cutoff и не позже чем за 2 часа. */
        fun scanFrom(now: Long): Long = if (cutoff > dayStart) minOf(now - 2 * HOUR, cutoff) else now - 2 * HOUR
    }

    /**
     * Проходит события с from по to, собирает интервалы «на экране» для пакетов из pkgs
     * и моменты заходов (переход на пакет с другого приложения или после выключения экрана).
     */
    fun scan(usm: UsageStatsManager, from: Long, to: Long, pkgs: Set<String>?): Raw {
        val events = usm.queryEvents(from, to)
        val e = UsageEvents.Event()
        val raw = Raw()
        var fg: String? = null
        var fgClass: String? = null   // какой экран (activity) пакета сейчас открыт
        var fgStart = 0L
        var lastPkg: String? = null
        var started = false            // было ли уже открытие приложения с начала прохода
        var firstOff = 0L              // первое выключение экрана до любого открытия
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val type = e.eventType
            val pkg = e.packageName
            val t = e.timeStamp
            // Свой прозрачный экран (попап/блокировка) не считаем ни заходом, ни приложением на экране.
            if (GATE_CLASS == e.className) continue
            when (type) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    started = true
                    if (fg != null && fg != pkg) {
                        close(raw, pkgs, fg, fgStart, t)
                        fg = null
                    }
                    fgClass = e.className
                    if (fg == null) {
                        fg = pkg
                        fgStart = t
                        if (pkg != lastPkg && (pkgs == null || pkg in pkgs)) raw.openTimes.getOrPut(pkg) { ArrayList() }.add(t)
                        lastPkg = pkg
                    }
                }
                // Уход засчитываем только по паузе именно открытого сейчас экрана.
                // ACTIVITY_STOPPED не учитываем: при переходе внутри приложения «остановка»
                // старого экрана приходит уже после открытия нового (в т.ч. того же класса).
                UsageEvents.Event.ACTIVITY_PAUSED -> {
                    // Приложение открыли до начала прохода (например, до полуночи): считаем его время с from.
                    if (fg == null && !started) {
                        started = true
                        close(raw, pkgs, pkg, from, if (firstOff > 0) firstOff else t)
                    }
                    if (pkg == fg && (fgClass == null || fgClass == e.className)) {
                        close(raw, pkgs, fg, fgStart, t)
                        fg = null
                        fgClass = null
                    }
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> {
                    if (!started && firstOff == 0L) firstOff = t
                    if (fg != null) close(raw, pkgs, fg, fgStart, t)
                    fg = null
                    fgClass = null
                    lastPkg = null
                }
            }
        }
        if (fg != null) close(raw, pkgs, fg, fgStart, to)
        raw.foreground = fg
        return raw
    }

    /**
     * Скользящий час и (если dailyLimit > 0) дневной лимит группы.
     * excluded — интервалы, которые не засчитываются (время на попапе); day может быть null — тогда
     * дневное время считается только по raw (raw должен начинаться с полуночи).
     */
    fun forGroup(raw: Raw, pkgs: Set<String>, limit: Long, dailyLimit: Long, excluded: List<LongArray>,
                 now: Long, day: Day?): Result {
        val r = forHour(raw, pkgs, limit, excluded, now)
        r.hourRemaining = r.remaining
        val dayStart = day?.dayStart ?: dayStarts(1)[0]
        val split = if (day != null) maxOf(day.cutoff, dayStart) else dayStart
        var used = 0L
        if (day != null) used += sumClipped(day.before, pkgs, dayStart, split, excluded)
        used += sumClipped(raw, pkgs, split, now, excluded)
        r.dayUsed = used
        if (dailyLimit > 0) {
            r.dayRemaining = maxOf(0L, dailyLimit - used)
            if (r.dayRemaining < r.remaining) r.remaining = r.dayRemaining
            if (r.dayRemaining < MIN) {
                r.dayExhausted = true
                r.availableAt = dayStart + DAY // завтра в полночь
            }
        }
        return r
    }

    /** Время группы с from до now: старая часть дня из кэша day, свежая — из raw. */
    fun usedSince(raw: Raw, pkgs: Set<String>, from: Long, now: Long, excluded: List<LongArray>?, day: Day?): Long {
        val dayStart = day?.dayStart ?: dayStarts(1)[0]
        val split = if (day != null) maxOf(day.cutoff, dayStart) else dayStart
        var used = 0L
        if (day != null && from < split) used += sumClipped(day.before, pkgs, from, split, excluded)
        used += sumClipped(raw, pkgs, maxOf(from, split), now, excluded)
        return used
    }

    /** Интервалы пакетов, обрезанные по [from, to), за вычетом исключённых. */
    fun clipped(raw: Raw, pkgs: Set<String>, from: Long, to: Long, excluded: List<LongArray>?): List<LongArray> {
        if (to <= from) return emptyList()
        val iv = ArrayList<LongArray>()
        for (p in pkgs) {
            for (x in raw.byPkg[p] ?: continue) {
                val a = maxOf(x[0], from)
                val b = minOf(x[1], to)
                if (b > a) iv.add(longArrayOf(a, b))
            }
        }
        return subtract(iv, excluded)
    }

    private fun sumClipped(raw: Raw, pkgs: Set<String>, from: Long, to: Long, excluded: List<LongArray>?) =
        clipped(raw, pkgs, from, to, excluded).sumOf { it[1] - it[0] }

    /** Скользящий час для группы. */
    private fun forHour(raw: Raw, pkgs: Set<String>, limit: Long, excluded: List<LongArray>, now: Long): Result {
        val iv = clipped(raw, pkgs, now - HOUR, now, excluded).sortedBy { it[0] }
        val r = Result()
        val used = iv.sumOf { it[1] - it[0] }
        r.used = used
        r.remaining = maxOf(0L, limit - used)
        // Скользящий час: самый старый заход в окне вернётся в лимит, когда выйдет из окна.
        iv.firstOrNull()?.let { r.returnAmount = it[1] - it[0]; r.returnAt = it[1] + HOUR }
        if (r.remaining < MIN) {
            // Сколько должно «выпасть» из окна, чтобы снова осталась минута.
            var excess = used - (limit - MIN)
            for (x in iv) {
                val len = x[1] - x[0]
                if (excess < len) {
                    r.availableAt = x[0] + excess + HOUR
                    break
                }
                excess -= len
            }
        }
        return r
    }

    /** Время по дням (индекс 0 — сегодня) из интервалов пакета. */
    fun perDay(intervals: List<LongArray>?, dayStarts: LongArray): LongArray {
        val out = LongArray(dayStarts.size)
        intervals ?: return out
        for (x in intervals) for (d in dayStarts.indices) {
            val a = maxOf(x[0], dayStarts[d])
            val b = minOf(x[1], dayStarts[d] + DAY)
            if (b > a) out[d] += b - a
        }
        return out
    }

    /** Время по часам суток (0..23) из интервалов, начиная с from. */
    fun perHourOfDay(intervals: List<LongArray>?, from: Long): LongArray {
        val out = LongArray(24)
        intervals ?: return out
        val c = Calendar.getInstance()
        for (x in intervals) {
            var a = maxOf(x[0], from)
            while (a < x[1]) {
                c.timeInMillis = a
                val h = c.get(Calendar.HOUR_OF_DAY)
                c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
                c.add(Calendar.HOUR_OF_DAY, 1)
                val b = minOf(x[1], c.timeInMillis)
                out[h] += b - a
                a = b
            }
        }
        return out
    }

    /** Начала последних n дней по местному времени: [0] — сегодня, [1] — вчера и т.д. */
    fun dayStarts(n: Int): LongArray {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return LongArray(n) { i -> if (i > 0) c.add(Calendar.DAY_OF_MONTH, -1); c.timeInMillis }
    }

    fun dayIndex(t: Long, dayStarts: LongArray): Int = dayStarts.indexOfFirst { t >= it }

    /** Вычитает из интервалов исключённые интервалы. */
    fun subtract(input: List<LongArray>, ex: List<LongArray>?): List<LongArray> {
        if (ex.isNullOrEmpty()) return input
        var cur = input
        for (x in ex) {
            val next = ArrayList<LongArray>()
            for (iv in cur) {
                if (x[1] <= iv[0] || x[0] >= iv[1]) { next.add(iv); continue }
                if (x[0] > iv[0]) next.add(longArrayOf(iv[0], x[0]))
                if (x[1] < iv[1]) next.add(longArrayOf(x[1], iv[1]))
            }
            cur = next
        }
        return cur
    }

    private fun close(raw: Raw, pkgs: Set<String>?, pkg: String, s: Long, e: Long) {
        if ((pkgs != null && pkg !in pkgs) || e <= s) return
        raw.byPkg.getOrPut(pkg) { ArrayList() }.add(longArrayOf(s, e))
    }
}
