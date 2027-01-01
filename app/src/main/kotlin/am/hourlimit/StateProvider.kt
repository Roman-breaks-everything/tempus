package am.hourlimit

import android.app.usage.UsageStatsManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import java.util.Calendar

/**
 * The state of the groups for other apps, read only: one row per group, in the order of the Groups tab.
 * Nothing here is secret (names of the groups and the time left), so any app may ask.
 */
class StateProvider : ContentProvider() {
    companion object {
        const val AUTHORITY = "am.hourlimit.state"
        val GROUPS: Uri = Uri.parse("content://$AUTHORITY/groups")
        val COLUMNS = arrayOf("id", "name", "state", "session_left_ms", "session_limit_ms", "day_left_ms", "day_limit_ms",
            "opens_at", "counting", "as_of")

        /** Told to whoever watches the address. Called only when something a reader shows has changed, not every second. */
        fun changed(c: Context) {
            try { c.contentResolver.notifyChange(GROUPS, null) } catch (_: Throwable) {}
        }

        /** "open", "locked", "day_done", "weekend", "break"; a group that is switched off is "off" and never gets here. */
        fun stateOf(r: Usage.Result?, ws: Weekend.State?): String = when {
            ws != null -> if (ws.onBreak) "break" else "weekend"
            r == null -> "open"
            r.dayExhausted -> "day_done"
            r.availableAt > 0 -> "locked"
            else -> "open"
        }
    }

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor {
        val out = MatrixCursor(COLUMNS)
        val c = context?.applicationContext ?: return out
        App.ctx = c
        // Tempus can't count or close anything (a setting is off or the service is gone): no rows, and the reason in the extras.
        val ready = hasUsageAccess(c) && !Setup.broken(Setup.problems(c))
        // The process was gone and this very question woke it: the service starts now and tells its readers when it is up.
        var working = ready
        if (ready && LimitService.instance == null) try { LimitService.start(c, "state query") } catch (t: Throwable) {
            FileLog.e("no start from a state query", t)
            working = false
        }
        out.extras = Bundle().apply { putBoolean("working", working) }
        if (uri.authority != AUTHORITY || uri.path != "/groups" || !working) return out
        try {
            val now = System.currentTimeMillis()
            val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val raw = Usage.scan(usm, minOf(Usage.dayStarts(1)[0], now - 2 * Usage.HOUR), now, null)
            val ex = LimitService.readExcluded(c)
            // With the screen off nothing is counted, whatever was open last.
            val fg = if (c.getSystemService(PowerManager::class.java).isInteractive) LimitService.countingGroup else null
            for (g in Groups.load(c)) {
                if (g.packages.isEmpty()) continue
                val daily: Long? = if (g.dailyLimitMs > 0) g.dailyLimitMs else null
                if (!g.enabled) {
                    out.addRow(arrayOf<Any?>(g.id, g.name, "off", g.limitMs, g.limitMs, daily, daily, null, 0, now))
                    continue
                }
                if (g.weekendOn(now)) {
                    // No limits today: the "session" is the time until the next break.
                    val ws = Weekend.state(c, g, raw, ex, now, null)
                    out.addRow(arrayOf<Any?>(g.id, g.name, stateOf(null, ws), if (ws.onBreak) 0L else ws.left, Weekend.PLAY, null, null,
                        if (ws.onBreak) ws.breakEnd else null, if (!ws.onBreak && fg == g.id) 1 else 0, now))
                    continue
                }
                val r = Usage.forGroup(raw, g.packages, g.limitMs, g.dailyLimitMs, ex, now, null, Prefs.bucket(c, g.id))
                val state = stateOf(r, null)
                val opens: Long? = when (state) {
                    "day_done" -> nextMidnight(now)
                    "locked" -> r.availableAt
                    else -> null
                }
                out.addRow(arrayOf<Any?>(g.id, g.name, state, if (state == "open") r.hourRemaining else 0L, g.limitMs,
                    if (daily != null) r.dayRemaining else null, daily, opens, if (state == "open" && fg == g.id) 1 else 0, now))
            }
        } catch (t: Throwable) {
            FileLog.e("state query failed", t)
        }
        return out
    }

    private fun nextMidnight(now: Long): Long = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, 1)
    }.timeInMillis

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.$AUTHORITY.group"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("read only")
    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int = throw UnsupportedOperationException("read only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int =
        throw UnsupportedOperationException("read only")
}
