package am.hourlimit

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import java.util.Calendar

/** Counts time in apps from UsageStats events: rolling hour, day and stats. */
object Usage {
    const val HOUR = 60L * 60 * 1000
    const val MIN = 60_000L
    const val DAY = 24 * HOUR
    const val GATE_CLASS = "am.hourlimit.GateActivity"

    /** Raw event pass: what's on screen now and intervals per package. */
    class Raw {
        var foreground: String? = null
        /** Apps that are on screen next to the foreground one (split screen, floating window). */
        val beside = ArrayList<String>()
        val byPkg = HashMap<String, MutableList<LongArray>>()
        val openTimes = HashMap<String, MutableList<Long>>()
    }

    /**
     * Saved state of a group's session limit: `spent` ms were used up to `baseAt`, later use is read from events.
     * lockUntil: end of the hour-long lock; 0 = never locked.
     */
    class Bucket(val lockUntil: Long, val baseAt: Long, val spent: Long)

    class Result {
        var used = 0L                       // group ms spent from the session limit
        var remaining = 0L                  // ms until the nearest limit, hourly or daily
        var availableAt = 0L                // when at least a minute is available again; 0 = already is
        var hourRemaining = 0L              // ms left of the session limit
        var dayUsed = 0L                    // group ms since midnight
        var dayRemaining = Long.MAX_VALUE   // ms until the daily limit; MAX = no daily limit
        var dayExhausted = false            // hit the daily limit
        var returnAmount = 0L               // locked: the whole limit comes back when the lock ends
        var returnAt = 0L                   // when the lock ends; 0 = not locked
    }

    /**
     * Daily tracking. Time from midnight to cutoff is computed rarely (every 10 minutes) and cached here,
     * the fresh part after cutoff comes from the per-second pass.
     */
    class Day {
        var dayStart = 0L
        var cutoff = 0L
        private var computedAt = 0L
        private var pkgsKey = ""
        var before = Raw()

        /** Recompute the cache if the day or the app set changed, or 10 minutes passed. */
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

        /**
         * Where the per-second pass starts: no later than cutoff and no later than 2 hours ago. Never after
         * cutoff: the cache covers the day only up to it, and a later start would drop the time in between.
         */
        fun scanFrom(now: Long): Long = minOf(now - 2 * HOUR, cutoff)
    }

    /**
     * Walks events from `from` to `to`, collects on-screen intervals for packages in pkgs
     * and open times (switching to the package from another app or after the screen was off).
     */
    fun scan(usm: UsageStatsManager, from: Long, to: Long, pkgs: Set<String>?): Raw {
        val events = usm.queryEvents(from, to)
        val e = UsageEvents.Event()
        val raw = Raw()
        var fg: String? = null
        var fgClass: String? = null   // which activity of the package is open now
        var fgStart = 0L
        var lastPkg: String? = null
        var started = false            // whether any app was opened since the pass started
        var firstOff = 0L              // first screen-off before any open
        // Split screen and floating windows: an app stays resumed while another one is opened next to it. Such an
        // app gets no pause when the other one comes up, so it is kept here (package -> since when) until its
        // pause or stop arrives, and its time goes on.
        val beside = HashMap<String, Long>()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val type = e.eventType
            val pkg = e.packageName
            val t = e.timeStamp
            // Our own transparent screen (picker/block) counts neither as an open nor as the app on screen.
            if (GATE_CLASS == e.className) continue
            when (type) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    started = true
                    if (fg != null && fg != pkg) {
                        beside[fg] = fgStart
                        fg = null
                    }
                    fgClass = e.className
                    val since = beside.remove(pkg)
                    if (since != null) {
                        // Back to an app that never left the screen: the same stay goes on.
                        fg = pkg
                        fgStart = since
                        lastPkg = pkg
                    } else if (fg == null) {
                        fg = pkg
                        fgStart = t
                        if (pkg != lastPkg && (pkgs == null || pkg in pkgs)) raw.openTimes.getOrPut(pkg) { ArrayList() }.add(t)
                        lastPkg = pkg
                    }
                }
                // Count leaving only on pause of the activity that is open now.
                // ACTIVITY_STOPPED is ignored: when navigating inside an app, the "stop"
                // of the old activity arrives after the new one opened (even of the same class).
                UsageEvents.Event.ACTIVITY_PAUSED -> {
                    // The app was opened before the pass started (e.g. before midnight): count its time from `from`.
                    if (fg == null && !started) {
                        started = true
                        close(raw, pkgs, pkg, from, if (firstOff > 0) firstOff else t)
                    }
                    if (pkg == fg && (fgClass == null || fgClass == e.className)) {
                        close(raw, pkgs, fg, fgStart, t)
                        fg = null
                        fgClass = null
                    }
                    beside.remove(pkg)?.let { close(raw, pkgs, pkg, it, t) }
                }
                // An app beside the foreground one is gone when it is stopped or destroyed (24), too.
                UsageEvents.Event.ACTIVITY_STOPPED, 24 -> beside.remove(pkg)?.let { close(raw, pkgs, pkg, it, t) }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> {
                    if (!started && firstOff == 0L) firstOff = t
                    if (fg != null) close(raw, pkgs, fg, fgStart, t)
                    for ((p, s) in beside) close(raw, pkgs, p, s, t)
                    beside.clear()
                    fg = null
                    fgClass = null
                    lastPkg = null
                }
            }
        }
        if (fg != null) close(raw, pkgs, fg, fgStart, to)
        for ((p, s) in beside) {
            close(raw, pkgs, p, s, to)
            raw.beside.add(p)
        }
        raw.foreground = fg
        App.ctx?.let { Shorts.addTo(it, raw, from, to, pkgs) }
        return raw
    }

    /**
     * Session limit (see forHour) and (if dailyLimit > 0) the group's daily limit.
     * excluded: intervals that don't count (time on the picker); day may be null, then
     * daily time is computed from raw only (raw must start at midnight).
     */
    fun forGroup(raw: Raw, pkgs: Set<String>, limit: Long, dailyLimit: Long, excluded: List<LongArray>,
                 now: Long, day: Day?, bucket: Bucket): Result {
        val r = forHour(raw, pkgs, limit, excluded, now, bucket)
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
            // The same threshold as for closing the app: while there is still time to open it, the day is not over.
            if (r.dayRemaining < 5_000L) {
                r.dayExhausted = true
                r.availableAt = dayStart + DAY // tomorrow at midnight
            }
        }
        return r
    }

    /** Group time from `from` to now: the old part of the day from the day cache, the fresh part from raw. */
    fun usedSince(raw: Raw, pkgs: Set<String>, from: Long, now: Long, excluded: List<LongArray>?, day: Day?): Long {
        val dayStart = day?.dayStart ?: dayStarts(1)[0]
        val split = if (day != null) maxOf(day.cutoff, dayStart) else dayStart
        var used = 0L
        if (day != null && from < split) used += sumClipped(day.before, pkgs, from, split, excluded)
        used += sumClipped(raw, pkgs, maxOf(from, split), now, excluded)
        return used
    }

    /** Package intervals clipped to [from, to), minus excluded ones. */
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

    /**
     * The session limit lives within one day: at midnight the whole limit is back and a lock, if any, ends.
     * Returns the state as of today; the same object if nothing changed.
     */
    fun today(b: Bucket): Bucket {
        val dayStart = dayStarts(1)[0]
        return if (b.baseAt in 1 until dayStart) Bucket(minOf(b.lockUntil, dayStart), dayStart, 0L) else b
    }

    /** When a lock that starts now ends: in an hour, but not later than midnight. */
    fun lockEnd(now: Long) = minOf(now + HOUR, dayStarts(1)[0] + DAY)

    /**
     * The group's session limit is a budget that only goes down: nothing comes back while some of it is left.
     * Once it runs out, the group is locked for an hour from that moment (or until midnight, if that is sooner),
     * and after the lock the whole limit is there again.
     */
    private fun forHour(raw: Raw, pkgs: Set<String>, limit: Long, excluded: List<LongArray>, now: Long, saved: Bucket): Result {
        val b = today(saved)
        val r = Result()
        if (b.lockUntil > now) {
            r.used = limit
            r.availableAt = b.lockUntil
            r.returnAmount = limit
            r.returnAt = b.lockUntil
            return r
        }
        // A lock that has ended starts the count anew: nothing before its end counts.
        val from = maxOf(b.baseAt, b.lockUntil)
        val before = if (b.lockUntil > b.baseAt) 0L else b.spent
        r.used = before + clipped(raw, pkgs, from, now, excluded).sumOf { it[1] - it[0] }
        r.remaining = maxOf(0L, limit - r.used)
        return r
    }

    /** Time per day (index 0 = today) from a package's intervals. */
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

    /** Time per hour of day (0..23) from intervals, starting at `from`. */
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

    /** Starts of the last n days in local time: [0] = today, [1] = yesterday, etc. */
    fun dayStarts(n: Int): LongArray {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return LongArray(n) { i -> if (i > 0) c.add(Calendar.DAY_OF_MONTH, -1); c.timeInMillis }
    }

    fun dayIndex(t: Long, dayStarts: LongArray): Int = dayStarts.indexOfFirst { t >= it }

    /** Subtracts excluded intervals from intervals. */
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
