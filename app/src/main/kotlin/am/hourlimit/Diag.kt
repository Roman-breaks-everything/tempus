package am.hourlimit

import android.app.ActivityManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock

/**
 * Log lines that tell afterwards why Tempus was not doing its job: the system killed it, froze it,
 * woke it late after the screen came on, or didn't show its window; and how long limited apps were
 * used meanwhile.
 */
object Diag {
    private val REASONS = arrayOf("?", "EXIT_SELF", "SIGNALED", "LOW_MEMORY", "CRASH", "CRASH_NATIVE", "ANR",
        "INIT_FAILURE", "PERMISSION_CHANGE", "EXCESSIVE_RESOURCE", "USER_REQUESTED", "USER_STOPPED",
        "DEPENDENCY_DIED", "OTHER", "FREEZER", "PACKAGE_STATE_CHANGE", "PACKAGE_UPDATED")

    /** Why earlier processes of the app ended (Android 11+): each exit is logged once. */
    fun exits(c: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            val seen = Prefs.diagExit(c)
            val list = c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(c.packageName, 0, 10)
                .filter { it.timestamp > seen }.sortedBy { it.timestamp }
            for (e in list) {
                FileLog.w("exit: at ${Fmt.clockOfDay(e.timestamp)} reason=${e.reason}/${REASONS.getOrElse(e.reason) { "?" }}" +
                    " sub=${e.toString().substringAfter("subreason=", "").substringBefore(' ')}" +
                    " importance=${e.importance} status=${e.status} process=${e.processName} desc=${e.description}")
            }
            list.lastOrNull()?.let { Prefs.setDiagExit(c, it.timestamp) }
        } catch (t: Throwable) {
            FileLog.e("diag exits failed", t)
        }
    }

    /** What the system currently allows the app: read at start and whenever it changes. */
    fun env(c: Context): String = try {
        val pm = c.getSystemService(PowerManager::class.java)
        val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        "battery_exempt=${pm.isIgnoringBatteryOptimizations(c.packageName)} allowlist=${Prefs.inGameAllowlist(c)}" +
            " keepalive=${Prefs.keepAliveWindow(c)} bucket=${usm.appStandbyBucket} power_save=${pm.isPowerSaveMode}" +
            " idle=${pm.isDeviceIdleMode} overlay=${android.provider.Settings.canDrawOverlays(c)} usage=${hasUsageAccess(c)}" +
            " shorts=${Shorts.isEnabled(c)}"
    } catch (t: Throwable) {
        "env failed: $t"
    }

    /** Milliseconds apps from the groups were on screen in [from, to): time Tempus didn't see is time nobody limited. */
    fun groupUse(c: Context, usm: UsageStatsManager, from: Long, to: Long): Long = try {
        val all = Groups.allPackages(Groups.load(c).filter { it.enabled && it.packages.isNotEmpty() })
        if (all.isEmpty() || to <= from) 0L
        else Usage.clipped(Usage.scan(usm, from, to, all), all, from, to, null).sumOf { it[1] - it[0] }
    } catch (t: Throwable) {
        FileLog.e("diag groupUse failed", t)
        -1L
    }

    /** Moments the screen came on in [from, to). */
    fun screenOns(usm: UsageStatsManager, from: Long, to: Long): List<Long> = try {
        val out = ArrayList<Long>()
        val ev = usm.queryEvents(from, to)
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.SCREEN_INTERACTIVE) out.add(e.timeStamp)
        }
        out
    } catch (t: Throwable) {
        emptyList()
    }

    /**
     * Cost of running: CPU time the process has used since it started (the app can't read its own share of the
     * battery, CPU time is the closest it can see), plus the battery level and whether the phone is charging.
     */
    fun power(c: Context): String = try {
        val bm = c.getSystemService(android.os.BatteryManager::class.java)
        "cpu=${android.os.Process.getElapsedCpuTime()} ms, battery=${bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)}%" +
            ", charging=${bm.isCharging}, uptime=${SystemClock.elapsedRealtime() / 1000} s"
    } catch (t: Throwable) {
        "power failed: $t"
    }

    /** At service start: how long the service was gone and what was used meanwhile. */
    fun down(c: Context, usm: UsageStatsManager, now: Long) {
        val alive = Prefs.alive(c)
        if (alive <= 0L) return
        FileLog.w("down: last alive ${Fmt.clockOfDay(alive)}, gone for ${(now - alive) / 1000} s, screen-ons meanwhile=" +
            "${screenOns(usm, alive, now).size}, group apps used meanwhile=${groupUse(c, usm, alive, now) / 1000} s," +
            " uptime=${SystemClock.elapsedRealtime() / 1000} s")
    }
}
