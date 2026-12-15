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

/** Виджет: экранное время за сегодня и время каждой группы. Обновляет сервис раз в минуту, пока экран включён. */
object Widget {
    private val worker = Executors.newSingleThreadExecutor()
    private val ROWS = intArrayOf(R.id.row0, R.id.row1, R.id.row2, R.id.row3)
    private val NAMES = intArrayOf(R.id.name0, R.id.name1, R.id.name2, R.id.name3)
    private val TIMES = intArrayOf(R.id.time0, R.id.time1, R.id.time2, R.id.time3)

    fun updateAsync(c: Context) {
        val app = c.applicationContext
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
        val groupTimes = ArrayList<Pair<String, Long>>()
        if (hasUsageAccess(c)) {
            val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val raw = Usage.scan(usm, dayStart, now, null)
            val skip = setOf(c.packageName, "com.android.systemui", homePackage(c))
            total = raw.byPkg.filterKeys { it !in skip }.values.sumOf { list -> list.sumOf { it[1] - maxOf(it[0], dayStart) } }
            for (g in Groups.load(c).filter { it.enabled && it.packages.isNotEmpty() }) {
                groupTimes.add(g.name to g.packages.sumOf { p -> raw.byPkg[p]?.sumOf { it[1] - maxOf(it[0], dayStart) } ?: 0L })
            }
        }
        // Вид зависит от размера: в один ряд — только общее время, выше — ещё и группы.
        for (id in ids) {
            val h = awm.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            awm.updateAppWidget(id, views(c, h in 1..99, total, groupTimes))
        }
    }

    private fun views(c: Context, small: Boolean, total: Long, groupTimes: List<Pair<String, Long>>): RemoteViews {
        val v = RemoteViews(c.packageName, if (small) R.layout.widget_small else R.layout.widget)
        v.setOnClickPendingIntent(R.id.widget_root,
            PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

        v.setTextViewText(R.id.total, if (total < 0) "—" else Fmt.dur(c, total))
        if (small) return v
        for (i in ROWS.indices) {
            val g = groupTimes.getOrNull(i)
            if (g == null) {
                v.setViewVisibility(ROWS[i], View.GONE)
                continue
            }
            v.setViewVisibility(ROWS[i], View.VISIBLE)
            v.setTextViewText(NAMES[i], g.first)
            v.setTextViewText(TIMES[i], Fmt.dur(c, g.second))
        }
        return v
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
