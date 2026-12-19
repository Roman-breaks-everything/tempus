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

/** Widget: screen time today and time per group. The service updates it once a minute while the screen is on. */
object Widget {
    private val worker = Executors.newSingleThreadExecutor()
    private val ROWS = intArrayOf(R.id.row0, R.id.row1, R.id.row2, R.id.row3, R.id.row4, R.id.row5, R.id.row6, R.id.row7)
    private val DOTS = intArrayOf(R.id.dot0, R.id.dot1, R.id.dot2, R.id.dot3, R.id.dot4, R.id.dot5, R.id.dot6, R.id.dot7)
    private val NAMES = intArrayOf(R.id.name0, R.id.name1, R.id.name2, R.id.name3, R.id.name4, R.id.name5, R.id.name6, R.id.name7)
    private val TIMES = intArrayOf(R.id.time0, R.id.time1, R.id.time2, R.id.time3, R.id.time4, R.id.time5, R.id.time6, R.id.time7)

    /** Widget line: a group (with a dot) or an app of the group (indented). */
    private class Line(val name: String, val time: Long, val group: Boolean)

    fun updateAsync(c: Context) {
        val app = c.applicationContext
        App.ctx = app
        worker.execute {
            try {
                update(app)
            } catch (t: Throwable) {
                FileLog.e("widget update failed", t)
            }
        }
    }

    private fun update(c: Context) {
        val awm = AppWidgetManager.getInstance(c)
        val ids = awm.getAppWidgetIds(ComponentName(c, WidgetProvider::class.java))
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        val dayStart = Usage.dayStarts(1)[0]
        var total = -1L
        val lines = ArrayList<Line>()
        if (hasUsageAccess(c)) {
            val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val raw = Usage.scan(usm, dayStart, now, null)
            val skip = setOf(c.packageName, "com.android.systemui", homePackage(c))
            total = raw.byPkg.filterKeys { it !in skip }.values.sumOf { list -> list.sumOf { it[1] - maxOf(it[0], dayStart) } }
            // A group followed by its apps, most used first, skipping zero.
            for (g in Groups.load(c).filter { it.enabled && it.packages.isNotEmpty() }) {
                val all = g.packages.map { p -> p to (raw.byPkg[p]?.sumOf { it[1] - maxOf(it[0], dayStart) } ?: 0L) }
                lines.add(Line(g.name, all.sumOf { it.second }, true))
                for ((p, t) in all.filter { it.second >= Usage.MIN }.sortedByDescending { it.second }) lines.add(Line(label(c, p), t, false))
            }
        }
        // The look depends on size. The background matches HyperOS folders: the launcher cell is taller than wide,
        // so transparent margins are left at top and bottom to keep 2x2 square, like a folder.
        val density = c.resources.displayMetrics.density
        for (id in ids) {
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
            // Header ~84dp, row ~20dp.
            val rows = if (heightDp <= 0f) 3 else ((heightDp - 84) / 20).toInt().coerceIn(1, ROWS.size)
            val v = views(c, small, total, lines.take(rows))
            v.setViewPadding(R.id.widget_root, 0, pad, 0, pad)
            // If the HyperOS launcher draws folder-style glass itself, our own background is not needed.
            val launcherBlur = o.getBoolean("background_blur_enable", false)
            if (launcherBlur) v.setInt(R.id.widget_bg, "setBackgroundResource", 0)
            FileLog.w("widget $id: ${w.toInt()}x${h.toInt()} launcher blur=$launcherBlur")
            awm.updateAppWidget(id, v)
        }
    }

    private fun views(c: Context, small: Boolean, total: Long, lines: List<Line>): RemoteViews {
        val v = RemoteViews(c.packageName, if (small) R.layout.widget_small else R.layout.widget)
        v.setOnClickPendingIntent(R.id.widget_root,
            PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

        v.setTextViewText(R.id.total, if (total < 0) "—" else Fmt.dur(c, total))
        if (small) return v
        for (i in ROWS.indices) {
            val l = lines.getOrNull(i)
            if (l == null) {
                v.setViewVisibility(ROWS[i], View.GONE)
                continue
            }
            v.setViewVisibility(ROWS[i], View.VISIBLE)
            // Apps have the dot hidden but its space kept, which indents them under the group name.
            v.setViewVisibility(DOTS[i], if (l.group) View.VISIBLE else View.INVISIBLE)
            v.setTextViewText(NAMES[i], l.name)
            v.setTextViewText(TIMES[i], Fmt.dur(c, l.time))
            val size = if (l.group) 13f else 12f
            v.setTextViewTextSize(NAMES[i], android.util.TypedValue.COMPLEX_UNIT_SP, size)
            v.setTextViewTextSize(TIMES[i], android.util.TypedValue.COMPLEX_UNIT_SP, size)
            val color = if (l.group) R.color.widget_text else R.color.widget_sub
            // From Android 12 the launcher resolves the color for the theme; on older versions, the theme at update time.
            if (android.os.Build.VERSION.SDK_INT >= 31) v.setColorStateList(NAMES[i], "setTextColor", color)
            else v.setTextColor(NAMES[i], c.getColor(color))
        }
        return v
    }

    private fun label(c: Context, pkg: String): String = if (pkg == Shorts.PKG) Shorts.LABEL else try {
        c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) {
        pkg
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
