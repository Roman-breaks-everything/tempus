package am.hourlimit

import android.app.PendingIntent
import android.app.usage.UsageStatsManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import java.util.concurrent.Executors

/**
 * Widget: screen time today and, per group, the time left with a bar.
 * The service updates it once a minute while the screen is on, so times are shown in whole minutes.
 */
object Widget {
    private val worker = Executors.newSingleThreadExecutor()
    private val BARS = intArrayOf(R.id.bar_ok, R.id.bar_warn)

    /** One group row. level: 0 = time left, 1 = under a quarter left, 2 = closed (empty bar, muted text). */
    private class Line(val name: String, val value: String, val of: String, val cap: String, val pct: Int, val level: Int)

    fun updateAsync(c: Context) {
        val app = c.applicationContext
        App.ctx = app
        worker.execute {
            try {
                update(Loc.wrap(app))
            } catch (t: Throwable) {
                FileLog.e("widget update failed", t)
            }
        }
    }

    private fun line(c: Context, g: Group, raw: Usage.Raw, ex: List<LongArray>, now: Long): Line {
        if (g.weekendOn(now)) {
            val ws = Weekend.state(c, g, raw, ex, now, null)
            val cap = c.getString(R.string.weekend_today)
            return if (ws.onBreak) Line(g.name, c.getString(R.string.widget_at, Fmt.time(ws.breakEnd)), "", cap, 0, 2)
            else Line(g.name, Fmt.dur(c, ws.left), c.getString(R.string.widget_of, Fmt.dur(c, Weekend.PLAY)), cap,
                (ws.left * 100 / Weekend.PLAY).toInt(), 0)
        }
        val r = Usage.forGroup(raw, g.packages, g.limitMs, g.dailyLimitMs, ex, now, null, Prefs.bucket(c, g.id))
        val daily = g.dailyLimitMs > 0
        if (r.dayExhausted) return Line(g.name, c.getString(R.string.widget_tomorrow), "", c.getString(R.string.widget_day_done), 0, 2)
        val cap = if (daily) c.getString(R.string.widget_day_left, Fmt.dur(c, r.dayRemaining)) else ""
        if (r.availableAt > 0) return Line(g.name, c.getString(R.string.widget_at, Fmt.time(r.availableAt)), "", cap, 0, 2)
        // The time the group can really be open for: the smaller of what is left of the session and of the day.
        val pct = (r.remaining * 100 / maxOf(1L, g.limitMs)).toInt().coerceIn(0, 100)
        return Line(g.name, Fmt.dur(c, r.remaining), c.getString(R.string.widget_of, Fmt.dur(c, g.limitMs)), cap, pct,
            if (pct < 25) 1 else 0)
    }

    private fun update(c: Context) {
        val awm = AppWidgetManager.getInstance(c)
        val ids = awm.getAppWidgetIds(ComponentName(c, WidgetProvider::class.java))
        // The second widget: one number, picked per widget when it is added.
        val smallIds = awm.getAppWidgetIds(ComponentName(c, SmallWidgetProvider::class.java))
        if (ids.isEmpty() && smallIds.isEmpty()) return
        val now = System.currentTimeMillis()
        val dayStart = Usage.dayStarts(1)[0]
        var total = -1L
        val lines = ArrayList<Line>()
        val byGroup = HashMap<String, Line>()
        if (hasUsageAccess(c)) {
            val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val raw = Usage.scan(usm, minOf(dayStart, now - 2 * Usage.HOUR), now, null)
            val skip = setOf(c.packageName, "com.android.systemui", homePackage(c))
            total = raw.byPkg.filterKeys { it !in skip }.values.sumOf { list -> list.sumOf { maxOf(0L, it[1] - maxOf(it[0], dayStart)) } }
            val ex = LimitService.readExcluded(c)
            for (g in Groups.load(c).filter { it.enabled && it.packages.isNotEmpty() }) {
                val l = line(c, g, raw, ex, now)
                lines.add(l)
                byGroup[g.id] = l
            }
        }
        // Tempus isn't doing its job (a setting is off or the service is gone): one muted line instead of the groups.
        val broken = Setup.broken(Setup.problems(c)) || LimitService.instance == null
        val down = Line(c.getString(R.string.widget_broken), "", "", "", 0, 2)
        if (broken) {
            lines.clear()
            lines.add(down)
        }
        // The look depends on size. The background matches HyperOS folders: the launcher cell is taller than wide,
        // so transparent margins are left at top and bottom to keep 2x2 square, like a folder.
        val density = c.resources.displayMetrics.density
        for (id in ids + smallIds) {
            val one = id in smallIds
            val o = awm.getAppWidgetOptions(id)
            val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).toFloat()
            val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).toFloat()
            val dpr = (o.get("appWidgetHostDpr") as? Number)?.toFloat() ?: density
            var pad = 0
            var heightDp = 0f
            if (w > 0 && h > 0) {
                // A 2x2 HyperOS folder is square, while a 2x2 widget cell is 137.5x154: use the same ratio.
                val target = h * 137.5f / 154f
                pad = ((h - target) / 2 * dpr).toInt()
                heightDp = target * dpr / density
            }
            val small = heightDp in 1f..99f
            // Two columns wide: no captions, only name, time left and bar.
            val narrow = w in 1f..199f
            // Padding 22dp, header ~32dp (~42 when narrow: the caption goes above). A full row needs ~48dp, a compact one ~28dp.
            val avail = heightDp - 22 - (if (narrow) 42 else 32)
            val full = !narrow && (heightDp <= 0f || lines.size * 48 <= avail)
            val rows = when {
                heightDp <= 0f -> 3
                full -> lines.size
                else -> (avail / 28).toInt().coerceAtLeast(1)
            }
            // The one-number widget keeps its look at any size; a group that is gone or off falls back to the screen time.
            val v = if (one) views(c, true, narrow, false, total, emptyList(), if (broken) down else byGroup[Prefs.smallWidget(c, id)])
            else views(c, small, narrow, full, total, lines.take(rows), null)
            v.setViewPadding(R.id.widget_root, 0, pad, 0, pad)
            FileLog.w("widget $id: ${w.toInt()}x${h.toInt()} " +
                if (one) "one=${Prefs.smallWidget(c, id).ifEmpty { "screen" }}" else "rows=${minOf(rows, lines.size)}/${lines.size} full=$full")
            awm.updateAppWidget(id, v)
        }
    }

    private fun views(c: Context, small: Boolean, narrow: Boolean, full: Boolean, total: Long, lines: List<Line>,
                      smallLine: Line?): RemoteViews {
        val v = RemoteViews(c.packageName, if (small) R.layout.widget_small else R.layout.widget)
        v.setOnClickPendingIntent(R.id.widget_root,
            // A tap opens the Stats page, also when the app is already open on another page.
            PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_STATS)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

        v.setTextViewText(R.id.total, if (total < 0) "—" else Fmt.dur(c, total))
        v.removeAllViews(R.id.rows)
        // Captions are set here, in the app's language: text left in the layout is resolved by the launcher
        // in the system language.
        if (small) {
            v.setTextViewText(R.id.title, c.getString(R.string.widget_title))
            val group = smallLine != null
            v.setViewVisibility(R.id.title, if (group) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.total, if (group) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.rows, if (group) View.VISIBLE else View.GONE)
            if (smallLine != null) v.addView(R.id.rows, row(c, smallLine, narrow = true, full = false))
            return v
        }
        val sp = android.util.TypedValue.COMPLEX_UNIT_SP
        v.setTextViewText(R.id.title, c.getString(R.string.widget_today))
        v.setTextViewText(R.id.title_top, c.getString(R.string.widget_today))
        v.setViewVisibility(R.id.title, if (narrow) View.GONE else View.VISIBLE)
        v.setViewVisibility(R.id.title_top, if (narrow) View.VISIBLE else View.GONE)
        v.setTextViewTextSize(R.id.total, sp, if (narrow) 19f else 24f)
        for (l in lines) v.addView(R.id.rows, row(c, l, narrow, full))
        return v
    }

    private fun row(c: Context, l: Line, narrow: Boolean, full: Boolean): RemoteViews {
        val sp = android.util.TypedValue.COMPLEX_UNIT_SP
        val r = RemoteViews(c.packageName, R.layout.widget_row)
        r.setTextViewText(R.id.row_name, l.name)
        r.setTextViewText(R.id.row_value, l.value)
        r.setTextViewText(R.id.row_of, l.of)
        r.setViewVisibility(R.id.row_of, if (narrow || l.of.isEmpty()) View.GONE else View.VISIBLE)
        r.setTextViewText(R.id.row_cap, l.cap)
        // Keep the caption's space when empty so that all rows look the same.
        r.setViewVisibility(R.id.row_cap, if (!full) View.GONE else if (l.cap.isEmpty()) View.INVISIBLE else View.VISIBLE)
        if (narrow) {
            r.setTextViewTextSize(R.id.row_name, sp, 13f)
            r.setTextViewTextSize(R.id.row_value, sp, 13f)
        }
        // A closed group has an empty bar: the "ok" one at zero shows just the grey track.
        val bar = if (l.level == 1) 1 else 0
        for (i in BARS.indices) {
            r.setViewVisibility(BARS[i], if (i == bar) View.VISIBLE else View.GONE)
            r.setProgressBar(BARS[i], 100, l.pct, false)
        }
        // ...and muted text, so it reads as inactive.
        val color = if (l.level == 2) R.color.widget_off else R.color.widget_text
        for (id in intArrayOf(R.id.row_name, R.id.row_value)) {
            // From Android 12 the launcher resolves the color for the theme; on older versions, the theme at update time.
            if (android.os.Build.VERSION.SDK_INT >= 31) r.setColorStateList(id, "setTextColor", color)
            else r.setTextColor(id, c.getColor(color))
        }
        return r
    }

    private fun homePackage(c: Context): String {
        val h = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return c.packageManager.resolveActivity(h, 0)?.activityInfo?.packageName ?: ""
    }
}

class WidgetProvider : AppWidgetProvider() {
    override fun onUpdate(c: Context, awm: AppWidgetManager, ids: IntArray) {
        Widget.updateAsync(c)
    }

    override fun onAppWidgetOptionsChanged(c: Context, awm: AppWidgetManager, id: Int, options: android.os.Bundle) {
        Widget.updateAsync(c)
    }
}

/** The one-number widget: screen time or one group, chosen in [WidgetConfigActivity] when the widget is added. */
class SmallWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(c: Context, awm: AppWidgetManager, ids: IntArray) {
        Widget.updateAsync(c)
    }

    override fun onAppWidgetOptionsChanged(c: Context, awm: AppWidgetManager, id: Int, options: android.os.Bundle) {
        Widget.updateAsync(c)
    }

    override fun onDeleted(c: Context, ids: IntArray) {
        for (id in ids) Prefs.clearSmallWidget(c, id)
    }
}
