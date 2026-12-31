package am.hourlimit

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The language chosen for Tempus in the system settings reaches activities, but a service and a widget
 * provider keep reading strings in the system language. This hands them a context in the app's language.
 */
object Loc {
    private var base: Context? = null
    private var tags = ""
    private var config: android.content.res.Configuration? = null
    private var made: Context? = null
    private var checkedAt = 0L

    @Synchronized
    fun wrap(c: Context): Context {
        if (android.os.Build.VERSION.SDK_INT < 33) return c
        val now = android.os.SystemClock.elapsedRealtime()
        val cfg = c.resources.configuration
        if (c !== base || now - checkedAt > 2000 || config?.diff(cfg) != 0) {
            checkedAt = now
            // No language picked for Tempus: the system one, asked for by name, since the context may hold a stale one.
            val t = try {
                val lm = c.getSystemService(android.app.LocaleManager::class.java)
                lm.applicationLocales.toLanguageTags().ifEmpty { lm.systemLocales.toLanguageTags() }
            } catch (e: Throwable) { "" }
            if (c !== base || t != tags || config?.diff(cfg) != 0) {
                base = c; tags = t; config = android.content.res.Configuration(cfg)
                made = if (t.isEmpty()) null else c.createConfigurationContext(
                    android.content.res.Configuration(cfg).apply { setLocales(android.os.LocaleList.forLanguageTags(t)) })
            }
        }
        return made ?: c
    }
}

/** Application context for code that has no Context at hand (set by the first component that starts). */
object App {
    @Volatile var ctx: Context? = null
}

/** Time formats. */
object Fmt {
    /** 4:12, or 1:05:00 from an hour up. */
    fun min(ms: Long): String {
        val s = maxOf(0L, ms) / 1000
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    /** 02:04, or 1:30:00 from an hour up. */
    fun clock(ms: Long): String {
        val s = maxOf(0L, ms) / 1000
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    fun time(t: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(t))
    /** Date and time to the second, for the log. */
    fun clockOfDay(t: Long): String = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(t))

    /** "1 h 05 min" / "25 min". */
    fun dur(c: Context, ms: Long): String {
        val m = ms / 60_000
        // Some seconds are not "0 min": there is still time.
        if (ms in 1 until 60_000) return "<" + c.getString(R.string.dur_m, 1)
        return if (m >= 60) c.getString(R.string.dur_hm, (m / 60).toInt(), (m % 60).toInt())
        else c.getString(R.string.dur_m, m.toInt())
    }
}

/** Log to files/log.txt (read via run-as) to investigate issues after logcat has rotated. */
object FileLog {
    private const val MAX = 2 * 1024 * 1024L
    private var hooked = false
    private var file: File? = null

    @Synchronized fun init(c: Context) {
        App.ctx = c.applicationContext
        file = File(c.filesDir, "log.txt")
        // A crash goes to the log too, then on to the system as usual.
        if (!hooked) {
            hooked = true
            val next = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { th, t ->
                try { e("uncaught in ${th.name}", t) } catch (_: Throwable) {}
                next?.uncaughtException(th, t)
            }
        }
    }

    @Synchronized fun w(msg: String) {
        Log.i(LimitService.TAG, msg)
        val f = file ?: return
        try {
            if (f.length() > MAX) {
                val old = File(f.parentFile, "log.old.txt")
                old.delete()
                f.renameTo(old)
            }
            f.appendText(SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date()) + " " + msg + "\n")
        } catch (_: Throwable) {
        }
    }

    fun e(msg: String, t: Throwable) {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        w("ERROR $msg\n$sw")
    }
}

/** Small settings in SharedPreferences "settings". */
object Prefs {
    private const val FILE = "settings"
    private val DEFAULT_PACKAGES = setOf("com.instagram.android", "com.instagram.barcelona", "com.reddit.frontpage")

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Old pre-groups settings, only for migrating into the first group. */
    fun legacyMinutes(c: Context) = sp(c).getInt("minutes", 5)
    fun legacyPackages(c: Context): Set<String> = sp(c).getStringSet("packages", DEFAULT_PACKAGES) ?: DEFAULT_PACKAGES

    /** Appearance: 0 = system, 1 = light, 2 = dark. */
    fun theme(c: Context) = sp(c).getInt("theme", 0)
    fun setTheme(c: Context, v: Int) = sp(c).edit().putInt("theme", v).apply()

    /** What the status notification shows on the lock screen: 0 = hidden, 1 = current group, 2 = all groups, 3 = current group with a bar. */
    /** A group's session limit state. The lock never ends further than an hour ahead, whatever is stored. */
    fun bucket(c: Context, groupId: String): Usage.Bucket {
        val p = sp(c)
        return Usage.Bucket(
            minOf(p.getLong("hour_lock_$groupId", 0L), System.currentTimeMillis() + Usage.HOUR),
            p.getLong("spent_at_$groupId", 0L), p.getLong("spent_$groupId", 0L))
    }
    /** The end of the lock exactly as stored, without the cap. */
    fun storedLock(c: Context, groupId: String) = sp(c).getLong("hour_lock_$groupId", 0L)
    fun setBucket(c: Context, groupId: String, b: Usage.Bucket): Usage.Bucket {
        sp(c).edit().putLong("hour_lock_$groupId", b.lockUntil).putLong("spent_at_$groupId", b.baseAt)
            .putLong("spent_$groupId", b.spent).apply()
        return b
    }
    /** A deleted group leaves nothing behind: a new group may get the same id and must start with a full limit. */
    fun clearGroup(c: Context, groupId: String) = sp(c).edit().remove("hour_lock_$groupId").remove("spent_at_$groupId")
        .remove("spent_$groupId").remove("break_$groupId").remove("warned_$groupId").remove("cfg_$groupId").apply()
    /** The end of the lock or break the "closed" notification was already shown for: one notification per closing. */
    fun warned(c: Context, groupId: String) = sp(c).getLong("warned_$groupId", 0L)
    fun setWarned(c: Context, groupId: String, until: Long) = sp(c).edit().putLong("warned_$groupId", until).apply()
    /** Groups that ran out: kept across restarts, so that "limit is back" still comes if the group reopened meanwhile. */
    fun exhausted(c: Context): Set<String> = HashSet(sp(c).getStringSet("exhausted", emptySet()) ?: emptySet())
    fun setExhausted(c: Context, ids: Set<String>) = sp(c).edit().putStringSet("exhausted", HashSet(ids)).apply()
    /** What the spent time of a group was last counted under: its apps, weekend or not, on or off. */
    fun groupSig(c: Context, groupId: String): String? = sp(c).getString("cfg_$groupId", null)
    fun setGroupSig(c: Context, groupId: String, sig: String) = sp(c).edit().putString("cfg_$groupId", sig).apply()
    /** Debuggable builds only: show the setup screen on every launch, as if nothing was turned on yet. */
    fun debugSetup(c: Context) = sp(c).getBoolean("debug_setup", false)
    fun setDebugSetup(c: Context, v: Boolean) = sp(c).edit().putBoolean("debug_setup", v).apply()
    /** When the service last ran its check: written every 15 s, read at start to see how long it was gone. */
    fun alive(c: Context) = sp(c).getLong("diag_alive", 0L)
    fun setAlive(c: Context, t: Long) = sp(c).edit().putLong("diag_alive", t).apply()
    /** Time of the last process exit already written to the log. */
    fun diagExit(c: Context) = sp(c).getLong("diag_exit", 0L)
    fun setDiagExit(c: Context, t: Long) = sp(c).edit().putLong("diag_exit", t).apply()
    /** The time picked on the slider last: minutes, null = all remaining; 1 before the first pick. */
    fun lastPick(c: Context): Int? = sp(c).getInt("last_pick", 1).takeIf { it > 0 }
    fun setLastPick(c: Context, minutes: Int?) = sp(c).edit().putInt("last_pick", minutes ?: -1).apply()
    /** The first-run setup screen was shown and closed. */
    fun setupSeen(c: Context) = sp(c).getBoolean("setup_seen", false)
    fun setSetupSeen(c: Context) = sp(c).edit().putBoolean("setup_seen", true).apply()
    /** The system notification dialog was already shown once. */
    fun notifAsked(c: Context) = sp(c).getBoolean("notif_asked", false)
    fun setNotifAsked(c: Context) = sp(c).edit().putBoolean("notif_asked", true).apply()
    fun lockMode(c: Context) = sp(c).getInt("lock_mode", 0)
    fun setLockMode(c: Context, v: Int) = sp(c).edit().putInt("lock_mode", v).apply()

    /** What one small widget shows: a group id, or "" for the screen time. Each widget keeps its own choice. */
    fun smallWidget(c: Context, widgetId: Int) = sp(c).getString("small_widget_$widgetId", "") ?: ""
    fun setSmallWidget(c: Context, widgetId: Int, v: String) = sp(c).edit().putString("small_widget_$widgetId", v).apply()
    fun clearSmallWidget(c: Context, widgetId: Int) = sp(c).edit().remove("small_widget_$widgetId").apply()

    fun keepAliveWindow(c: Context) = sp(c).getBoolean("keepalive_window", false)
    fun setKeepAliveWindow(c: Context, on: Boolean) = sp(c).edit().putBoolean("keepalive_window", on).apply()

    /** Whether Tempus is on the HyperOS com.miui.game.allowlist; null = couldn't read it. */
    fun inGameAllowlist(c: Context): Boolean? = try {
        val v = android.provider.Settings.System.getString(c.contentResolver, "com.miui.game.allowlist")
        v != null && v.split("_").contains(c.packageName)
    } catch (t: Throwable) {
        FileLog.e("read allowlist failed", t)
        null
    }

}

/**
 * Tempus event log: blocks and declines ("Don't open").
 * File files/stats.txt, lines "time_ms<TAB>package<TAB>type". Kept for 30 days.
 */
object Stats {
    const val BLOCK = "block"
    const val DECLINE = "decline"
    private const val KEEP = 30L * 24 * 60 * 60 * 1000

    data class Event(val time: Long, val pkg: String, val type: String)

    private fun file(c: Context) = File(c.filesDir, "stats.txt")

    @Synchronized fun add(c: Context, pkg: String, type: String) {
        try {
            file(c).appendText("${System.currentTimeMillis()}\t$pkg\t$type\n")
        } catch (e: Exception) {
            FileLog.e("stats add failed", e)
        }
    }

    @Synchronized fun read(c: Context, since: Long): List<Event> {
        val f = file(c)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Event>()
        val keep = ArrayList<String>()
        val cutoff = System.currentTimeMillis() - KEEP
        try {
            f.forEachLine { line ->
                val p = line.split("\t")
                if (p.size != 3) return@forEachLine
                val t = p[0].toLongOrNull() ?: return@forEachLine
                if (t >= cutoff) keep.add(line)
                if (t >= since) out.add(Event(t, p[1], p[2]))
            }
            // Drop old entries so the file doesn't grow forever.
            f.writeText(keep.joinToString("") { it + "\n" })
        } catch (e: Exception) {
            FileLog.e("stats read failed", e)
        }
        return out
    }
}
